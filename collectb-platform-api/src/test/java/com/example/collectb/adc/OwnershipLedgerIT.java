package com.example.collectb.adc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;

import com.example.collectb.PostgresTestcontainerConfiguration;
import com.example.collectb.adc.entity.Adc;
import com.example.collectb.adc.entity.OwnershipRecord;
import com.example.collectb.adc.model.AcquisitionType;
import com.example.collectb.adc.model.OwnershipStatus;
import com.example.collectb.adc.repository.AdcRepository;
import com.example.collectb.adc.service.CardNotFoundException;
import com.example.collectb.adc.service.CardNotMovableException;
import com.example.collectb.adc.service.CardReservationService;
import com.example.collectb.adc.service.CardReservationService.Purpose;
import com.example.collectb.adc.service.CardTransferService;
import com.example.collectb.adc.service.NoActiveOwnerException;
import com.example.collectb.adc.service.OwnershipLedgerService;
import com.example.collectb.pack.PackRecordForger;

/** A-09: one active owner per ADC, and the ledger only closes and appends. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(PostgresTestcontainerConfiguration.class)
class OwnershipLedgerIT {

	private static final AtomicLong NEXT_SERIAL = new AtomicLong(4_000_000L);

	@Autowired
	private OwnershipLedgerService ledger;

	@Autowired
	private AdcRepository adcRepository;

	@Autowired
	private CardReservationService reservations;

	@Autowired
	private CardTransferService transfers;

	@Autowired
	private TransactionTemplate tx;

	@Autowired
	private JdbcTemplate jdbc;

	@Autowired
	private MockMvc mockMvc;

	private UUID templateId;
	private UUID brandId;
	private UUID alice;
	private UUID bob;
	private UUID adcId;

	private UUID registerCollector() throws Exception {
		String email = "own-" + UUID.randomUUID() + "@example.com";
		mockMvc.perform(post("/api/v1/auth/register").contentType(MediaType.APPLICATION_JSON)
				.content("""
						{"email": "%s", "displayName": "Owner", "password": "Abc12345!"}
						""".formatted(email)))
				.andExpect(status().isCreated());
		return jdbc.queryForObject("SELECT c.collector_id FROM collector c JOIN platform_user u ON u.user_id = c.user_id WHERE u.email = ?",
				UUID.class, email);
	}

	@BeforeEach
	void setUp() throws Exception {
		var row = jdbc.queryForMap("""
				SELECT t.template_id, c.brand_id FROM collectible_template t
				JOIN collection c ON c.collection_id = t.collection_id ORDER BY t.template_id LIMIT 1
				""");
		templateId = (UUID) row.get("template_id");
		brandId = (UUID) row.get("brand_id");
		alice = registerCollector();
		bob = registerCollector();
		adcId = adcRepository.saveAndFlush(Adc.pending(templateId, brandId, alice, NEXT_SERIAL.getAndIncrement())).getAdcId();
	}

	@AfterEach
	void cleanUp() {
		PackRecordForger.run(jdbc, "DELETE FROM card_transfer WHERE adc_id = '" + adcId + "'");
		jdbc.update("DELETE FROM card_reservation WHERE adc_id = ?", adcId);
		jdbc.update("DELETE FROM ownership_record WHERE adc_id = ?", adcId);
		jdbc.update("DELETE FROM adc WHERE adc_id = ?", adcId);
	}

	private static Instant now() {
		return Instant.now().truncatedTo(ChronoUnit.MICROS);
	}

	@Test
	void theFirstOwnerIsRecordedAsAnOpenIssuanceInterval() {
		OwnershipRecord first = ledger.openInitial(adcId, alice, null, now());

		assertThat(first.getStatus()).isEqualTo(OwnershipStatus.ACTIVE);
		assertThat(first.getAcquisitionType()).isEqualTo(AcquisitionType.ISSUANCE);
		assertThat(first.getValidTo()).isNull();
		assertThat(ledger.currentOwner(adcId)).get().extracting(OwnershipRecord::getCollectorId).isEqualTo(alice);
	}

	@Test
	void aSecondOpenIntervalForTheSameAdcIsRejectedByTheDatabase() {
		ledger.openInitial(adcId, alice, null, now());

		assertThatThrownBy(() -> ledger.openInitial(adcId, bob, null, now()))
				.isInstanceOf(DataIntegrityViolationException.class);
		assertThat(ledger.history(adcId)).hasSize(1);
	}

	@Test
	void aTransferClosesTheOldIntervalAndAppendsTheNewOneWithoutOverwriting() {
		Instant start = now();
		OwnershipRecord first = ledger.openInitial(adcId, alice, null, start);
		Instant at = start.plusSeconds(60);

		OwnershipRecord second = ledger.transfer(adcId, bob, null, AcquisitionType.TRANSFER, at);

		var history = ledger.history(adcId);
		assertThat(history).hasSize(2);
		OwnershipRecord closed = history.get(0);
		assertThat(closed.getOwnershipId()).isEqualTo(first.getOwnershipId());
		assertThat(closed.getCollectorId()).isEqualTo(alice);
		assertThat(closed.getStatus()).isEqualTo(OwnershipStatus.TRANSFERRED);
		assertThat(closed.getValidFrom()).isEqualTo(start);
		assertThat(closed.getValidTo()).isEqualTo(at);
		assertThat(history.get(1).getOwnershipId()).isEqualTo(second.getOwnershipId());
		assertThat(ledger.currentOwner(adcId)).get().extracting(OwnershipRecord::getCollectorId).isEqualTo(bob);
	}

	@Test
	void aClosedIntervalCannotBeClosedAgainAndOwnerFieldsAreNeverUpdatedInPlace() {
		OwnershipRecord first = ledger.openInitial(adcId, alice, null, now());
		ledger.transfer(adcId, bob, null, AcquisitionType.TRANSFER, now().plusSeconds(1));

		OwnershipRecord closed = ledger.history(adcId).get(0);
		assertThat(closed.getOwnershipId()).isEqualTo(first.getOwnershipId());
		assertThatThrownBy(() -> closed.close(OwnershipStatus.REVOKED, now().plusSeconds(2)))
				.isInstanceOf(IllegalStateException.class);
		// the owner column is not updatable through JPA, so a stale-entity save cannot rewrite history
		assertThat(jdbc.queryForObject("SELECT collector_id FROM ownership_record WHERE ownership_id = ?", UUID.class,
				first.getOwnershipId())).isEqualTo(alice);
	}

	@Test
	void aCloseWithoutASuccessorLeavesNoActiveOwnerAndFurtherTransfersFail() {
		ledger.openInitial(adcId, alice, null, now());
		assertThatThrownBy(() -> ledger.closeWithoutSuccessor(adcId, OwnershipStatus.ACTIVE, now()))
				.isInstanceOf(IllegalArgumentException.class);

		ledger.closeWithoutSuccessor(adcId, OwnershipStatus.REVOKED, now().plusSeconds(1));

		assertThat(ledger.currentOwner(adcId)).isEmpty();
		assertThat(ledger.history(adcId)).hasSize(1).first().extracting(OwnershipRecord::getStatus)
				.isEqualTo(OwnershipStatus.REVOKED);
		assertThatThrownBy(() -> ledger.transfer(adcId, bob, null, AcquisitionType.TRANSFER, now().plusSeconds(2)))
				.isInstanceOf(NoActiveOwnerException.class);	}

	@Test
	void anIssuanceCannotBeRecordedAsATransfer() {
		ledger.openInitial(adcId, alice, null, now());

		assertThatThrownBy(() -> ledger.transfer(adcId, bob, null, AcquisitionType.ISSUANCE, now().plusSeconds(1)))
				.isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void databaseChecksKeepStatusAndValidToInStep() {
		assertThatThrownBy(() -> jdbc.update("""
				INSERT INTO ownership_record (adc_id, collector_id, acquisition_type, status, valid_from)
				VALUES (?, ?, 'ISSUANCE', 'TRANSFERRED', now())
				""", adcId, alice)).isInstanceOf(DataIntegrityViolationException.class);
		assertThatThrownBy(() -> jdbc.update("""
				INSERT INTO ownership_record (adc_id, collector_id, acquisition_type, status, valid_from, valid_to)
				VALUES (?, ?, 'ISSUANCE', 'ACTIVE', now(), now())
				""", adcId, alice)).isInstanceOf(DataIntegrityViolationException.class);
		assertThatThrownBy(() -> jdbc.update("""
				INSERT INTO ownership_record (adc_id, collector_id, acquisition_type, status, valid_from, valid_to)
				VALUES (?, ?, 'ISSUANCE', 'TRANSFERRED', now(), now() - interval '1 day')
				""", adcId, alice)).isInstanceOf(DataIntegrityViolationException.class);
	}

	@Test
	void concurrentTransfersOfTheSameAdcNeverLeaveTwoOwnersOrALostInterval() throws Exception {
		ledger.openInitial(adcId, alice, null, now());
		int threads = 8;
		ExecutorService pool = Executors.newFixedThreadPool(threads);
		CountDownLatch start = new CountDownLatch(1);
		java.util.List<Future<Boolean>> results = new java.util.ArrayList<>();
		for (int i = 0; i < threads; i++) {
			UUID target = i % 2 == 0 ? bob : alice;
			results.add(pool.submit(() -> {
				start.await();
				try {
					ledger.transfer(adcId, target, null, AcquisitionType.TRANSFER, Instant.now().truncatedTo(ChronoUnit.MICROS));
					return true;
				}
				catch (RuntimeException e) {
					return false;
				}
			}));
		}
		start.countDown();
		int succeeded = 0;
		for (Future<Boolean> f : results) {
			if (f.get()) {
				succeeded++;
			}
		}
		pool.shutdown();

		// a transfer whose timestamp is older than the interval it closes is rightly refused, so not all must succeed
		assertThat(succeeded).isPositive();
		var history = ledger.history(adcId);
		assertThat(history).hasSize(succeeded + 1);
		assertThat(history.stream().filter(OwnershipRecord::isOpen).count()).isEqualTo(1);
	}

	private void issuedTo(UUID collector) {
		ledger.openInitial(adcId, collector, null, now().minusSeconds(60));
		jdbc.update("UPDATE adc SET mint_status = 'CONFIRMED', issuance_status = 'ISSUED', issued_at = now() WHERE adc_id = ?",
				adcId);
	}

	private UUID reserve(UUID collector) {
		UUID reference = UUID.randomUUID();
		tx.executeWithoutResult(s -> reservations.reserve(adcId, collector, Purpose.GIFT, reference));
		return reference;
	}

	@Test
	void aReservedCardMovesOnlyForWhatReservedIt() {
		issuedTo(alice);
		UUID reference = reserve(alice);

		assertThatThrownBy(() -> reserve(alice)).isInstanceOf(CardNotMovableException.class);
		assertThatThrownBy(() -> ledger.transfer(adcId, bob, null, AcquisitionType.TRANSFER, now()))
				.isInstanceOf(CardNotMovableException.class);
		assertThatThrownBy(() -> ledger.closeWithoutSuccessor(adcId, OwnershipStatus.REVOKED, now()))
				.isInstanceOf(CardNotMovableException.class);

		tx.executeWithoutResult(s -> transfers.transfer(Purpose.GIFT, reference, bob));

		assertThat(ledger.currentOwner(adcId)).get().extracting(OwnershipRecord::getCollectorId).isEqualTo(bob);
		assertThat(ledger.history(adcId)).hasSize(2);
		assertThat(jdbc.queryForObject("SELECT status FROM card_reservation WHERE reference_id = ?", String.class,
				reference)).isEqualTo("CONSUMED");
		assertThatThrownBy(() -> tx.executeWithoutResult(s -> transfers.transfer(Purpose.GIFT, reference, alice)))
				.isInstanceOf(CardNotFoundException.class);
	}

	@Test
	void aReleasedCardIsFreeAgain() {
		issuedTo(alice);
		UUID reference = reserve(alice);

		tx.executeWithoutResult(s -> reservations.release(Purpose.GIFT, reference));

		assertThatThrownBy(() -> tx.executeWithoutResult(s -> transfers.transfer(Purpose.GIFT, reference, bob)))
				.isInstanceOf(CardNotFoundException.class);
		reserve(alice);
	}

	@Test
	void onlyItsHolderReservesACardAndOnlyWhenItCanMove() {
		ledger.openInitial(adcId, alice, null, now().minusSeconds(60));
		assertThatThrownBy(() -> reserve(bob)).isInstanceOf(CardNotFoundException.class);
		assertThatThrownBy(() -> reserve(alice)).as("not minted yet").isInstanceOf(CardNotMovableException.class);

		jdbc.update("UPDATE adc SET mint_status = 'CONFIRMED', issuance_status = 'ISSUED', issued_at = now(), asset_status = 'FROZEN' WHERE adc_id = ?",
				adcId);
		assertThatThrownBy(() -> reserve(alice)).as("frozen").isInstanceOf(CardNotMovableException.class);

		jdbc.update("UPDATE adc SET asset_status = 'ACTIVE' WHERE adc_id = ?", adcId);
		UUID reference = reserve(alice);
		assertThatThrownBy(() -> reserve(bob)).as("a stranger is not told that it is reserved")
				.isInstanceOf(CardNotFoundException.class);
		jdbc.update("UPDATE adc SET asset_status = 'FROZEN' WHERE adc_id = ?", adcId);
		assertThatThrownBy(() -> tx.executeWithoutResult(s -> transfers.transfer(Purpose.GIFT, reference, bob)))
				.as("frozen after it was promised").isInstanceOf(CardNotMovableException.class);
		assertThat(ledger.currentOwner(adcId)).get().extracting(OwnershipRecord::getCollectorId).isEqualTo(alice);
	}

	@Test
	void aMovedCardWaitsForTheChainBeforeItMovesAgainAndTheRecordIsWrittenOnce() {
		issuedTo(alice);
		UUID first = reserve(alice);
		tx.executeWithoutResult(s -> transfers.transfer(Purpose.GIFT, first, bob));

		assertThatThrownBy(() -> reserve(bob)).isInstanceOf(CardNotMovableException.class);
		assertThatThrownBy(() -> jdbc.update("UPDATE card_transfer SET to_collector_id = from_collector_id WHERE adc_id = ?",
				adcId)).isInstanceOf(DataIntegrityViolationException.class);

		jdbc.update("UPDATE card_transfer SET chain_status = 'CONFIRMED' WHERE adc_id = ?", adcId);
		UUID second = reserve(bob);
		tx.executeWithoutResult(s -> transfers.transfer(Purpose.GIFT, second, alice));
		assertThat(ledger.history(adcId)).hasSize(3);
	}
}
