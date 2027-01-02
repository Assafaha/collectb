package com.example.collectb.adc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

import com.example.collectb.PostgresTestcontainerConfiguration;
import com.example.collectb.adc.service.IssuableTemplatePort;
import com.example.collectb.adc.service.TemplateNotIssuableException;

/** A-06: the ADC-side template check accepts only a published template in a published collection. */
@SpringBootTest
@Import(PostgresTestcontainerConfiguration.class)
class IssuableTemplateIT {

	@Autowired
	private IssuableTemplatePort templates;

	@Autowired
	private JdbcTemplate jdbc;

	private UUID templateId;
	private UUID collectionId;
	private UUID brandId;
	private String templateStatus;
	private String collectionStatus;

	@BeforeEach
	void setUp() {
		var row = jdbc.queryForMap("""
				SELECT t.template_id, t.collection_id, c.brand_id, t.publish_status, c.release_status
				FROM collectible_template t JOIN collection c ON c.collection_id = t.collection_id
				WHERE t.publish_status = 'PUBLISHED' AND c.release_status = 'PUBLISHED' ORDER BY t.template_id LIMIT 1
				""");
		templateId = (UUID) row.get("template_id");
		collectionId = (UUID) row.get("collection_id");
		brandId = (UUID) row.get("brand_id");
		templateStatus = (String) row.get("publish_status");
		collectionStatus = (String) row.get("release_status");
	}

	@AfterEach
	void restore() {
		jdbc.update("UPDATE collectible_template SET publish_status = ? WHERE template_id = ?", templateStatus, templateId);
		jdbc.update("UPDATE collection SET release_status = ? WHERE collection_id = ?", collectionStatus, collectionId);
	}

	@Test
	void aPublishedTemplateInAPublishedCollectionIsIssuable() {
		var info = templates.requireIssuable(templateId, brandId);

		assertThat(info.templateId()).isEqualTo(templateId);
		assertThat(info.brandId()).isEqualTo(brandId);
		assertThat(info.editionSize()).isPositive();
	}

	@Test
	void anUnpublishedTemplateOrCollectionCannotBeIssued() {
		for (String status : new String[] { "DRAFT", "READY_FOR_REVIEW", "APPROVED", "RETIRED" }) {
			jdbc.update("UPDATE collectible_template SET publish_status = ? WHERE template_id = ?", status, templateId);
			assertThatThrownBy(() -> templates.requireIssuable(templateId, brandId)).as(status)
					.isInstanceOfSatisfying(TemplateNotIssuableException.class,
							e -> assertThat(e.getReason()).isEqualTo(TemplateNotIssuableException.Reason.NOT_PUBLISHED));
		}
		jdbc.update("UPDATE collectible_template SET publish_status = ? WHERE template_id = ?", templateStatus, templateId);
		jdbc.update("UPDATE collection SET release_status = 'DRAFT' WHERE collection_id = ?", collectionId);
		assertThatThrownBy(() -> templates.requireIssuable(templateId, brandId)).isInstanceOfSatisfying(
				TemplateNotIssuableException.class,
				e -> assertThat(e.getReason()).isEqualTo(TemplateNotIssuableException.Reason.NOT_PUBLISHED));
	}

	@Test
	void anotherBrandsTemplateIsNotFoundWhateverItsStatus() {
		for (String status : new String[] { "PUBLISHED", "DRAFT" }) {
			jdbc.update("UPDATE collectible_template SET publish_status = ? WHERE template_id = ?", status, templateId);
			assertThatThrownBy(() -> templates.requireIssuable(templateId, UUID.randomUUID())).isInstanceOfSatisfying(
					TemplateNotIssuableException.class,
					e -> assertThat(e.getReason()).isEqualTo(TemplateNotIssuableException.Reason.NOT_FOUND));
		}
	}

	@Test
	void anUnknownTemplateIsNotFound() {
		assertThatThrownBy(() -> templates.requireIssuable(UUID.randomUUID(), brandId)).isInstanceOfSatisfying(
				TemplateNotIssuableException.class,
				e -> assertThat(e.getReason()).isEqualTo(TemplateNotIssuableException.Reason.NOT_FOUND));
	}

}
