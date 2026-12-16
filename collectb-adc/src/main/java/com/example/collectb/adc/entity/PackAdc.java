package com.example.collectb.adc.entity;

import java.io.Serializable;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;

import org.hibernate.annotations.Immutable;

/** Which ADC came out of which pack. Read only: {@code PackFillService} writes it once. */
@Entity
@Immutable
@IdClass(PackAdc.Key.class)
@Table(name = "pack_adc")
public class PackAdc {

	public record Key(UUID packId, int position) implements Serializable {
	}

	@Id
	@Column(name = "pack_id")
	private UUID packId;

	@Id
	@Column(name = "position")
	private int position;

	@Column(name = "adc_id")
	private UUID adcId;

	protected PackAdc() {
	}
}
