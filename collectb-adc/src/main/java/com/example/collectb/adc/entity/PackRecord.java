package com.example.collectb.adc.entity;

import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import org.hibernate.annotations.Immutable;

/** A pack's status, for queries that must hide sealed contents. Read only. */
@Entity
@Immutable
@Table(name = "pack")
public class PackRecord {

	@Id
	@Column(name = "pack_id")
	private UUID packId;

	@Column(name = "pack_status")
	private String status;

	protected PackRecord() {
	}
}
