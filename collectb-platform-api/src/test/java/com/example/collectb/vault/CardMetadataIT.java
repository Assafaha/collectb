package com.example.collectb.vault;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import com.example.collectb.OwnerJdbc;
import com.example.collectb.catalog.service.MediaStorageException;
import com.example.collectb.catalog.service.MediaStoragePort;
import com.example.collectb.PostgresTestcontainerConfiguration;
import com.example.collectb.adc.service.CardMetadataService;
import com.example.collectb.adc.service.EditionAllocationService;
import com.example.collectb.commerce.mock.MockPaymentProvider;
import com.example.collectb.commerce.service.CheckoutHoldService;
import com.example.collectb.commerce.service.HoldOrder;
import com.example.collectb.commerce.service.PurchaseService;
import com.example.collectb.commerce.service.RawProviderEvent;
import com.example.collectb.pack.PackFixtures;
import com.example.collectb.pack.PackFixtures.Slot;
import com.example.collectb.pack.PackRecordForger;

/**
 * CAT-09: every card gets a public token when it is created and a metadata file before it is minted; the file is
 * written once, hashes to what is recorded, and is shown only for an issued card whose pack is open.
 */
@SpringBootTest(properties = { "collectb.commerce.hold.sweep-enabled=false",
		"collectb.commerce.purchase.recovery-enabled=false", "collectb.commerce.reconciliation.enabled=false",
		"collectb.pack-mint.enabled=false", "collectb.pack-transfer.enabled=false" })
@AutoConfigureMockMvc
@Import(PostgresTestcontainerConfiguration.class)
class CardMetadataIT {

	private static final String PACKS = "/api/v1/collectors/me/packs";
	private static final String FILES = "/api/v1/card-metadata/";
	private static final int CARDS = 3;

	@Autowired
	private com.example.collectb.collector.service.CollectorEligibilityPolicy eligibility;
	@Autowired
	private MockMvc mockMvc;
	@Autowired
	private JdbcTemplate jdbc;
	@Autowired
	private EditionAllocationService editions;
	@Autowired
	private CheckoutHoldService holds;
	@Autowired
	private PurchaseService purchases;
	@Autowired
	private MockPaymentProvider provider;
	@Autowired
	private com.example.collectb.adc.service.PackMintService mints;
	@Autowired
	private com.example.collectb.custody.service.CustodyPort custody;
	@Autowired
	private com.example.collectb.blockchain.service.BlockchainPort blockchain;
	@Autowired
	private com.example.collectb.blockchain.provider.ChainProvider chain;
	@Autowired
	private com.example.collectb.blockchain.provider.SandboxChainScenario scenario;
	@Autowired
	private CardMetadataService metadata;
	@MockitoSpyBean
	private MediaStoragePort storage;

	private record Collector(String token, UUID collectorId) {
	}

	private PackFixtures fixtures;
	private UUID brandId;
	private List<UUID> templates;
	private Collector alice;
	private HoldOrder order;

	@BeforeEach
	void buyAPack() throws Exception {
		org.mockito.Mockito.reset(storage);
		provider.release();
		provider.drainEvents();
		fixtures = new PackFixtures(jdbc, editions);
		brandId = fixtures.brand();
		UUID collectionId = fixtures.collection(brandId, "PUBLISHED");
		jdbc.update("""
				INSERT INTO brand_commercial_terms (terms_id, brand_id, effective_from, hold_minutes, platform_fee_bps,
					payout_schedule, payout_currency, minimum_payout_minor, reserve_days, created_by_user_id, created_at)
				VALUES (?, ?, now() - interval '1 day', 25, 750, 'MONTHLY', 'USD', 1000, 14, ?, now())
				""", UUID.randomUUID(), brandId, fixtures.user());
		templates = IntStream.range(0, CARDS).mapToObj(i -> fixtures.template(collectionId, "PUBLISHED", 5)).toList();
		UUID definition = fixtures.pack(brandId, collectionId, "PUBLISHED", null, null,
				new Slot(2, templates.get(0), templates.get(1)), new Slot(1, templates.get(2)));
		alice = registerCollector();
		order = holds.hold(alice.collectorId(), definition, UUID.randomUUID().toString()).order();
		purchases.pay(order.orderId(), alice.collectorId());
		for (List<RawProviderEvent> batch = provider.drainEvents(); !batch.isEmpty(); batch = provider.drainEvents()) {
			batch.forEach(purchases::onProviderEvent);
		}
		assertThat(packStatus()).isEqualTo("SEALED");
	}

	@AfterEach
	void cleanUp() {
		org.mockito.Mockito.reset(storage);
		String packs = "(SELECT pack_id FROM pack WHERE brand_id = '" + brandId + "')";
		String adcs = "(SELECT adc_id FROM adc WHERE brand_id = '" + brandId + "')";
		String sales = "(SELECT transaction_id FROM transaction WHERE brand_id = '" + brandId + "')";
		jdbc.update("DELETE FROM outbox_event WHERE aggregate_id IN " + packs);
		jdbc.update("DELETE FROM blockchain_token WHERE adc_id IN " + adcs);
		jdbc.update("DELETE FROM blockchain_mint_request WHERE request_key LIKE 'pack-mint:%' AND NOT EXISTS "
				+ "(SELECT 1 FROM blockchain_token t WHERE t.request_key = blockchain_mint_request.request_key)");
		jdbc.update("DELETE FROM pack_mint_item WHERE pack_id IN " + packs);
		jdbc.update("DELETE FROM pack_mint WHERE pack_id IN " + packs);
		PackRecordForger.run(jdbc, "DELETE FROM pack_adc WHERE pack_id IN " + packs);
		jdbc.update("DELETE FROM ownership_record WHERE adc_id IN " + adcs);
		templates.forEach(t -> jdbc.update("DELETE FROM edition_serial WHERE template_id = ?", t));
		jdbc.update("DELETE FROM adc WHERE brand_id = ?", brandId);
		PackRecordForger.run(jdbc,
				"DELETE FROM brand_payout_batch_item WHERE batch_id IN (SELECT batch_id FROM brand_payout_batch "
						+ "WHERE brand_id = '" + brandId + "')",
				"DELETE FROM brand_payout_batch WHERE brand_id = '" + brandId + "'",
				"DELETE FROM brand_payout_accrual WHERE brand_id = '" + brandId + "'");
		jdbc.update("DELETE FROM purchase_order WHERE brand_id = ?", brandId);
		jdbc.update("DELETE FROM payment_webhook_event WHERE attempt_id IN "
				+ "(SELECT attempt_id FROM payment_attempt WHERE transaction_id IN " + sales + ")");
		jdbc.update("DELETE FROM payment_attempt WHERE transaction_id IN " + sales);
		jdbc.update("DELETE FROM settlement_record WHERE transaction_id IN " + sales);
		jdbc.update("DELETE FROM transaction WHERE brand_id = ?", brandId);
		jdbc.update("DELETE FROM brand_commercial_terms WHERE brand_id = ?", brandId);
		fixtures.cleanUp();
	}

	@Test
	void everyCardHasAUniquePublicTokenFromTheMomentTheyAreCreated() {
		List<String> tokens = tokens();

		assertThat(tokens).hasSize(CARDS).doesNotHaveDuplicates().allMatch(t -> t.matches("[A-Za-z0-9_-]{43}"));
		assertThat(jdbc.queryForObject("SELECT count(*) FROM card_metadata WHERE brand_id = ? AND generated_at IS NULL",
				Integer.class, brandId)).isEqualTo(CARDS);
	}

	@Test
	void nothingIsMintedWhileAFileCannotBeWrittenAndTheMintGoesOnOnceItCan() {
		scenario.reset();
		org.mockito.Mockito.doThrow(new MediaStorageException("The storage is down", null)).when(storage)
				.storePrivate(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
						org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.anyLong());
		mints.request(order.packId());
		mintToTheEnd();

		assertThat(issuedCards()).isZero();
		assertThat(mintStatus(1)).isEqualTo("PENDING");
		assertThat(jdbc.queryForObject("SELECT count(*) FROM registry_entry r JOIN adc a ON a.adc_id = r.adc_id "
				+ "WHERE a.brand_id = ?", Integer.class, brandId)).isZero();

		org.mockito.Mockito.reset(storage);
		mintToTheEnd();

		assertThat(mintStatus(1)).isEqualTo("CONFIRMED");
		assertThat(issuedCards()).isEqualTo(CARDS);
		assertThat(jdbc.queryForObject("SELECT count(*) FROM card_metadata WHERE brand_id = ? AND generated_at IS NOT NULL",
				Integer.class, brandId)).isEqualTo(CARDS);
	}

	@Test
	void aTemplateThatWasNeverPublishedHoldsTheMintBack() {
		scenario.reset();
		jdbc.update("UPDATE collectible_template SET publish_status = 'DRAFT' WHERE template_id = ?", templates.get(0));
		mints.request(order.packId());
		mintToTheEnd();

		assertThat(mintStatus(1)).isEqualTo("PENDING");
		assertThat(issuedCards()).isZero();
	}

	@Test
	void aRetiredTemplateStillGivesItsFile() {
		scenario.reset();
		jdbc.update("UPDATE collectible_template SET publish_status = 'RETIRED' WHERE template_id = ?", templates.get(0));
		mints.request(order.packId());
		mintToTheEnd();

		assertThat(mintStatus(1)).isEqualTo("CONFIRMED");
	}

	@Test
	void theFileHashesToWhatIsRecordedAndHoldsNoSecret() throws Exception {
		mintOnce();

		for (String[] row : rows()) {
			UUID adcId = UUID.fromString(row[0]);
			byte[] bytes = storage.readPrivate(brandId, row[1], 1024 * 1024);
			assertThat(sha256(bytes)).isEqualTo(row[2]);
			String file = new String(bytes, StandardCharsets.UTF_8);
			long serial = jdbc.queryForObject("SELECT serial FROM adc WHERE adc_id = ?", Long.class, adcId);
			assertThat(file).contains("\"adcId\":\"" + adcId + "\"", "\"serial\":" + serial + ",",
					"\"templateId\":\"" + jdbc.queryForObject("SELECT template_id FROM adc WHERE adc_id = ?", UUID.class,
							adcId) + "\"", "\"brandId\":\"" + brandId + "\"");
			String salt = HexFormat.of().formatHex(jdbc.queryForObject(
					"SELECT proof_salt FROM registry_entry WHERE adc_id = ?", byte[].class, adcId));
			assertThat(file).doesNotContain(salt).doesNotContain(row[3]);
		}
	}

	@Test
	void aWrittenFileCannotBeChangedOrRemoved() {
		mintOnce();
		UUID adcId = UUID.fromString(rows().get(0)[0]);

		assertThatThrownBy(() -> jdbc.update("UPDATE card_metadata SET storage_key = 'brands/x' WHERE adc_id = ?", adcId))
				.hasMessageContaining("written once");
		assertThatThrownBy(() -> jdbc.update("UPDATE card_metadata SET public_token = ? WHERE adc_id = ?",
				"A".repeat(43), adcId)).hasMessageContaining("written once");
		assertThatThrownBy(() -> jdbc.update("DELETE FROM card_metadata WHERE adc_id = ?", adcId))
				.hasMessageContaining("written once");
		// one call is one transaction, so the temporary table is there when the row is deleted
		assertThatThrownBy(() -> jdbc.execute("CREATE TEMPORARY TABLE adc (adc_id UUID) ON COMMIT DROP; "
				+ "DELETE FROM public.card_metadata WHERE adc_id = '" + adcId + "'")).hasMessageContaining("written once");
		assertThatThrownBy(() -> OwnerJdbc.of(jdbc).execute("TRUNCATE card_metadata")).hasMessageContaining("written once");
		String key = rows().get(0)[1];
		metadata.generatePending(100);
		assertThat(rows().get(0)[1]).as("a second run writes nothing new").isEqualTo(key);
	}

	@Test
	void manyWritersAtOnceLeaveOneConsistentFilePerCard() throws Exception {
		ExecutorService pool = Executors.newFixedThreadPool(4);
		List<Future<Boolean>> calls = new ArrayList<>();
		for (int i = 0; i < 4; i++) {
			calls.add(pool.submit(() -> metadata.ensureGenerated(order.packId())));
		}
		for (Future<Boolean> call : calls) {
			assertThat(call.get(60, TimeUnit.SECONDS)).isTrue();
		}
		pool.shutdown();

		assertThat(rows()).hasSize(CARDS);
		for (String[] row : rows()) {
			assertThat(sha256(storage.readPrivate(brandId, row[1], 1024 * 1024))).isEqualTo(row[2]);
		}
	}

	@Test
	void aFileIsShownOnlyForAnIssuedCardWhoseBoxIsOpen() throws Exception {
		String token = tokens().get(0);
		String unknown = "Z".repeat(43);
		MvcResult none = mockMvc.perform(get(FILES + unknown)).andExpect(status().isNotFound()).andReturn();
		String notFound = none.getResponse().getContentAsString();
		assertThat(none.getResponse().getHeader("Cache-Control")).contains("no-store");

		// created, nothing written, pack sealed
		assertSameNotFound(token, notFound);
		mintOnce();
		// written, issued, but the pack is still sealed
		assertThat(packStatus()).isEqualTo("SEALED");
		assertSameNotFound(token, notFound);
		assertSameNotFound("short", notFound);
		assertSameNotFound("a.b".repeat(15) + "!", notFound);
		assertThat(mockMvc.perform(get(FILES + "../../etc/passwd")).andReturn().getResponse().getStatus())
				.as("refused by the request firewall or not found, never served").isIn(400, 404);

		mockMvc.perform(post(PACKS + "/" + order.packId() + "/open").header("Authorization", "Bearer " + alice.token()))
				.andExpect(status().isOk());

		MvcResult shown = mockMvc.perform(get(FILES + token)).andExpect(status().isOk()).andReturn();
		byte[] body = shown.getResponse().getContentAsByteArray();
		String expectedHash = jdbc.queryForObject("SELECT metadata_hash FROM card_metadata WHERE public_token = ?",
				String.class, token);
		assertThat(sha256(body)).isEqualTo(expectedHash);
		assertThat(shown.getResponse().getHeader("ETag")).isEqualTo("\"" + expectedHash + "\"");
		assertThat(shown.getResponse().getHeader("Cache-Control")).contains("public", "max-age=86400");
		assertThat(shown.getResponse().getContentType()).startsWith(MediaType.APPLICATION_JSON_VALUE);
	}

	@Test
	void anOpenedCardWhoseFileCannotBeReadIsUnavailableNotMissing() throws Exception {
		mintOnce();
		mockMvc.perform(post(PACKS + "/" + order.packId() + "/open").header("Authorization", "Bearer " + alice.token()))
				.andExpect(status().isOk());
		org.mockito.Mockito.doThrow(new MediaStorageException("The storage is down", null)).when(storage)
				.readPrivate(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
						org.mockito.ArgumentMatchers.anyLong());

		MvcResult result = mockMvc.perform(get(FILES + tokens().get(0))).andReturn();

		assertThat(result.getResponse().getStatus()).isEqualTo(503);
		assertThat(result.getResponse().getHeader("Cache-Control")).contains("no-store");
		assertThat(result.getResponse().getContentAsString()).doesNotContain(tokens().get(0));
	}

	@Test
	void aPackCardWithoutAMetadataRowHoldsTheMintBack() {
		scenario.reset();
		UUID card = jdbc.queryForObject("SELECT adc_id FROM pack_adc WHERE pack_id = ? LIMIT 1", UUID.class, order.packId());
		OwnerJdbc.of(jdbc).execute("ALTER TABLE card_metadata DISABLE TRIGGER USER");
		try {
			jdbc.update("DELETE FROM card_metadata WHERE adc_id = ?", card);
		}
		finally {
			OwnerJdbc.of(jdbc).execute("ALTER TABLE card_metadata ENABLE TRIGGER USER");
		}
		mints.request(order.packId());
		mintToTheEnd();

		assertThat(mintStatus(1)).isEqualTo("PENDING");
		assertThat(issuedCards()).isZero();
	}

	@Test
	void theTokenAppearsInNothingASealedPackShows() throws Exception {
		mintOnce();
		List<String> tokens = tokens();
		String list = mockMvc.perform(get(PACKS).header("Authorization", "Bearer " + alice.token()))
				.andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
		String events = String.join(" ", jdbc.queryForList("SELECT payload::text FROM outbox_event WHERE aggregate_id = ?",
				String.class, order.packId()));

		tokens.forEach(token -> assertThat(list).doesNotContain(token));
		tokens.forEach(token -> assertThat(events).doesNotContain(token));
	}

	// ---- helpers ------------------------------------------------------------------------------------------

	private void assertSameNotFound(String token, String expectedBody) throws Exception {
		MvcResult result = mockMvc.perform(get(FILES + token)).andReturn();
		assertThat(result.getResponse().getStatus()).isEqualTo(404);
		assertThat(result.getResponse().getContentAsString()).isEqualTo(expectedBody);
		assertThat(result.getResponse().getHeader("Cache-Control")).contains("no-store");
	}

	private void mintOnce() {
		scenario.reset();
		mints.request(order.packId());
		mintToTheEnd();
		assertThat(mintStatus(1)).isEqualTo("CONFIRMED");
	}

	private void mintToTheEnd() {
		var run = new com.example.collectb.packmint.PackMintOrchestrator(mints, custody, blockchain, eligibility,
				Duration.ofHours(1));
		for (int i = 0; i < 12; i++) {
			run.runOnce();
			((com.example.collectb.blockchain.provider.SandboxChainProvider) chain).mine(1);
		}
	}

	private List<String> tokens() {
		return jdbc.queryForList("SELECT public_token FROM card_metadata WHERE brand_id = ? ORDER BY adc_id", String.class,
				brandId);
	}

	/** adc id, storage key, file hash and public token of every written card. */
	private List<String[]> rows() {
		return jdbc.query("""
				SELECT adc_id, storage_key, metadata_hash, public_token FROM card_metadata
				WHERE brand_id = ? AND generated_at IS NOT NULL ORDER BY adc_id
				""", (rs, i) -> new String[] { rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4) },
				brandId);
	}

	private int issuedCards() {
		return jdbc.queryForObject("SELECT count(*) FROM adc WHERE brand_id = ? AND issuance_status = 'ISSUED' "
				+ "AND mint_status = 'CONFIRMED'", Integer.class, brandId);
	}

	private String mintStatus(int attempt) {
		return jdbc.queryForObject("SELECT mint_status FROM pack_mint WHERE pack_id = ? AND attempt = ?", String.class,
				order.packId(), attempt);
	}

	private String packStatus() {
		return jdbc.queryForObject("SELECT pack_status FROM pack WHERE pack_id = ?", String.class, order.packId());
	}

	private static String sha256(byte[] bytes) {
		try {
			return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
		}
		catch (java.security.NoSuchAlgorithmException e) {
			throw new IllegalStateException(e);
		}
	}

	private Collector registerCollector() throws Exception {
		String email = "meta-" + UUID.randomUUID() + "@example.com";
		String response = mockMvc.perform(post("/api/v1/auth/register").contentType(MediaType.APPLICATION_JSON)
				.content("""
						{"email": "%s", "displayName": "Meta", "password": "Abc12345!"}
						""".formatted(email)))
				.andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
		UUID collectorId = jdbc.queryForObject(
				"SELECT c.collector_id FROM collector c JOIN platform_user u ON u.user_id = c.user_id WHERE u.email = ?",
				UUID.class, email);
		jdbc.update("UPDATE collector SET birth_date = DATE '1990-01-01', age_confirmed_at = now(), country = 'US', "
				+ "region = 'NY' WHERE collector_id = ?", collectorId);
		return new Collector(response.split("\"accessToken\":\"")[1].split("\"")[0], collectorId);
	}
}
