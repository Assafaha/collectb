package com.example.collectb.community;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Component;

import com.example.collectb.brand.service.LicensedBrandDirectory;
import com.example.collectb.brand.service.LicensedBrandDirectory.LicensedBrand;
import com.example.collectb.community.service.ChatBrandPolicy;

/** A room follows its brand's licence: open while active, read-only while suspended, otherwise not there. */
@Component
public class ChatBrandPolicyAdapter implements ChatBrandPolicy {

	private final LicensedBrandDirectory brands;

	public ChatBrandPolicyAdapter(LicensedBrandDirectory brands) {
		this.brands = brands;
	}

	@Override
	public List<BrandRoom> rooms() {
		return brands.all().stream().map(ChatBrandPolicyAdapter::room).toList();
	}

	@Override
	public Optional<BrandRoom> room(UUID brandId) {
		return brands.find(brandId).map(ChatBrandPolicyAdapter::room);
	}

	private static BrandRoom room(LicensedBrand brand) {
		return new BrandRoom(brand.brandId(), brand.name(), brand.active());
	}
}
