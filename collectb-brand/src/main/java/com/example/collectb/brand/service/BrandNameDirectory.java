package com.example.collectb.brand.service;

import java.util.List;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.example.collectb.brand.repository.BrandRepository;

/** The names of all brands, whatever their licence, so that nobody else can appear under one. */
@Service
public class BrandNameDirectory {

	private final BrandRepository repository;

	public BrandNameDirectory(BrandRepository repository) {
		this.repository = repository;
	}

	@Transactional(readOnly = true)
	public List<String> names() {
		return repository.findAllNames();
	}
}
