package com.example.collectb.publiccatalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import com.example.collectb.PostgresTestcontainerConfiguration;
import com.example.collectb.adc.service.EditionAllocationService;
import com.example.collectb.pack.PackFixtures;
import com.example.collectb.pack.PackFixtures.Slot;

/** PK-53: what a signed-out visitor sees of packs on sale. */
@SpringBootTest(properties = "collectb.catalog.public-packs-cache=PT0S")
@AutoConfigureMockMvc
@Import(PostgresTestcontainerConfiguration.class)
class PublicPackIT {

	@Autowired
	private MockMvc mvc;
	@Autowired
	private EditionAllocationService editions;
	@Autowired
	private JdbcTemplate jdbc;

	private PackFixtures fixtures;
	private UUID brandId;
	private UUID collectionId;

	@BeforeEach
	void setUp() {
		fixtures = new PackFixtures(jdbc, editions);
		brandId = fixtures.brand();
		collectionId = fixtures.collection(brandId, "PUBLISHED");
	}

	@AfterEach
	void cleanUp() {
		fixtures.cleanUp();
	}

	private String list() throws Exception {
		return mvc.perform(get("/api/v1/catalog/packs")).andExpect(status().isOk()).andReturn().getResponse()
				.getContentAsString();
	}

	@Test
	void listsAPackOnSaleWithItsOddsAndNothingAboutItsContents() throws Exception {
		UUID template = fixtures.template(collectionId, "PUBLISHED", 5);
		UUID pack = fixtures.pack(brandId, collectionId, "PUBLISHED", null, null, new Slot(1, template));

		assertThat(list()).contains(pack.toString(), "\"priceMinor\":499", "\"collectionId\":\"" + collectionId, "\"cardCount\":1", "\"weightBp\":10000",
				"Pack test").doesNotContain(template.toString(), "stock", "serial");
	}

	@Test
	void leavesOutPacksThatCannotBeBought() throws Exception {
		UUID template = fixtures.template(collectionId, "PUBLISHED", 5);
		UUID draft = fixtures.pack(brandId, collectionId, "DRAFT", null, null, new Slot(1, template));
		UUID over = fixtures.pack(brandId, collectionId, "PUBLISHED", null,
				Instant.now().minus(1, ChronoUnit.DAYS), new Slot(1, template));
		UUID soldOut = fixtures.pack(brandId, collectionId, "PUBLISHED", null, null,
				new Slot(1, fixtures.template(collectionId, "PUBLISHED", 0)));

		assertThat(list()).doesNotContain(draft.toString(), over.toString(), soldOut.toString());
	}

	@Test
	void leavesOutASuspendedBrand() throws Exception {
		UUID pack = fixtures.pack(brandId, collectionId, "PUBLISHED", null, null,
				new Slot(1, fixtures.template(collectionId, "PUBLISHED", 5)));
		jdbc.update("UPDATE brand SET license_status = 'SUSPENDED' WHERE brand_id = ?", brandId);

		assertThat(list()).doesNotContain(pack.toString());
	}

	@Test
	void leavesOutASetThatIsNotReleasedYet() throws Exception {
		UUID pack = fixtures.pack(brandId, collectionId, "PUBLISHED", null, null,
				new Slot(1, fixtures.template(collectionId, "PUBLISHED", 5)));
		jdbc.update("UPDATE collection SET release_start_at = now() + interval '1 day' WHERE collection_id = ?",
				collectionId);

		assertThat(list()).doesNotContain(pack.toString());
	}

	@Test
	void cannotBeWrittenTo() throws Exception {
		mvc.perform(post("/api/v1/catalog/packs")).andExpect(status().is4xxClientError());
	}
}
