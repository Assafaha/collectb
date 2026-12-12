package com.example.collectb.pack.web;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.example.collectb.pack.model.PackDefinitionStatus;
import com.example.collectb.pack.model.PackSlotType;
import com.example.collectb.pack.service.PackView;

public record PackResponse(UUID packDefinitionId, UUID brandId, String name, long priceMinor, String currency,
		Instant saleStartsAt, Instant saleEndsAt, PackDefinitionStatus status, int packSize, List<Slot> slots,
		UUID createdByUserId, UUID updatedByUserId, UUID approvedByUserId, Instant approvedAt, UUID publishedByUserId,
		Instant publishedAt, UUID retiredByUserId, Instant retiredAt, String reviewComment, long version,
		Instant createdAt, Instant updatedAt) {

	public record Slot(UUID packSlotId, int slotOrder, PackSlotType slotType, String rarity, int itemCount,
			List<UUID> templateIds) {
	}

	static PackResponse from(PackView view) {
		var pack = view.definition();
		return new PackResponse(pack.getPackDefinitionId(), pack.getBrandId(), pack.getName(), pack.getPriceMinor(),
				pack.getCurrency(), pack.getSaleStartsAt(), pack.getSaleEndsAt(), pack.getStatus(), view.packSize(),
				view.slots().stream()
						.map(s -> new Slot(s.slot().getPackSlotId(), s.slot().getSlotOrder(), s.slot().getSlotType(),
								s.slot().getRarity(), s.slot().getItemCount(), s.templateIds()))
						.toList(),
				pack.getCreatedByUserId(), pack.getUpdatedByUserId(), pack.getApprovedByUserId(), pack.getApprovedAt(),
				pack.getPublishedByUserId(), pack.getPublishedAt(), pack.getRetiredByUserId(), pack.getRetiredAt(),
				pack.getReviewComment(), pack.getVersion(), pack.getCreatedAt(), pack.getUpdatedAt());
	}
}
