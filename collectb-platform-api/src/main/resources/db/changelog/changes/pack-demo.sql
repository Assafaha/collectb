-- Development sample packs for the seeded Pokemon brand (see 014-seed-pack-demo.xml). Different sizes, odds and
-- lifecycle states. Ids end in the pack's number. Written by Satoshi and approved and published by the second brand
-- admin, as the independent-review rule requires.

-- Without commercial terms a held pack cannot be paid for.
insert into brand_commercial_terms (terms_id, brand_id, effective_from, hold_minutes, platform_fee_bps,
                                    payout_schedule, payout_currency, minimum_payout_minor, reserve_days,
                                    created_by_user_id, created_at)
select '99999999-0000-0000-0000-000000000001', '11111111-1111-1111-1111-111111111111', now(), 10, 1500,
       'MONTHLY', 'USD', 2500, 14, u.user_id, now()
from platform_user u
where u.email = 'admin@example.com';

insert into pack_definition (pack_definition_id, brand_id, collection_id, name, card_count, price_minor, currency,
                             sale_starts_at, status, created_by_user_id, updated_by_user_id, approved_by_user_id,
                             approved_at, published_by_user_id, published_at, created_at, updated_at)
select cast(p.id as uuid), '11111111-1111-1111-1111-111111111111', cast(p.collection_id as uuid), p.name,
       p.card_count, p.price_minor, 'USD',
       now() + make_interval(days => p.starts_in_days),
       p.status, author.user_id, author.user_id,
       case when p.status in ('APPROVED', 'PUBLISHED') then reviewer.user_id end,
       case when p.status in ('APPROVED', 'PUBLISHED') then now() end,
       case when p.status = 'PUBLISHED' then reviewer.user_id end,
       case when p.status = 'PUBLISHED' then now() end,
       now(), now()
from (values
        ('77777777-0000-0000-0000-000000000001', 'Kanto Mini Pack', '22222222-2222-2222-2222-222222222223', 3, 199, 'PUBLISHED', cast(null as int)),
        ('77777777-0000-0000-0000-000000000002', 'Kanto Booster', '22222222-2222-2222-2222-222222222223', 5, 499, 'PUBLISHED', cast(null as int)),
        ('77777777-0000-0000-0000-000000000003', 'Kanto Classic Booster', '22222222-2222-2222-2222-222222222223', 10, 999, 'PUBLISHED', cast(null as int)),
        ('77777777-0000-0000-0000-000000000004', 'Kanto Jumbo Box', '22222222-2222-2222-2222-222222222223', 20, 1799, 'PUBLISHED', cast(null as int)),
        ('77777777-0000-0000-0000-000000000005', 'Kanto Premium Pack', '22222222-2222-2222-2222-222222222223', 5, 1999, 'PUBLISHED', cast(null as int)),
        ('77777777-0000-0000-0000-000000000006', 'Ultra Chase Card', '22222222-2222-2222-2222-222222222223', 1, 2999, 'PUBLISHED', cast(null as int)),
        ('77777777-0000-0000-0000-000000000007', 'Celebrations Charizard', '22222222-2222-2222-2222-222222222222', 1, 1499, 'PUBLISHED', cast(null as int)),
        ('77777777-0000-0000-0000-000000000008', 'Kanto Holiday Pack (coming soon)', '22222222-2222-2222-2222-222222222223', 5, 799, 'PUBLISHED', 30),
        ('77777777-0000-0000-0000-000000000009', 'Kanto Evolution Pack (draft)', '22222222-2222-2222-2222-222222222223', 5, 599, 'DRAFT', cast(null as int)),
        ('77777777-0000-0000-0000-000000000010', 'Kanto Starter Pack (in review)', '22222222-2222-2222-2222-222222222223', 3, 299, 'READY_FOR_REVIEW', cast(null as int)),
        ('77777777-0000-0000-0000-000000000011', 'Kanto Collector Pack (approved)', '22222222-2222-2222-2222-222222222223', 6, 1299, 'APPROVED', cast(null as int))
     ) as p(id, name, collection_id, card_count, price_minor, status, starts_in_days),
     platform_user author, platform_user reviewer
where author.email = 'Satoshi@example.com' and reviewer.email = 'reviewer@example.com';

insert into pack_slot (pack_slot_id, pack_definition_id, item_count, slot_order)
select cast(s.id as uuid), cast(s.pack_id as uuid), s.item_count, s.slot_order
from (values
        ('88888888-0000-0000-0001-000000000001', '77777777-0000-0000-0000-000000000001', 2, 1),
        ('88888888-0000-0000-0001-000000000002', '77777777-0000-0000-0000-000000000001', 1, 2),
        ('88888888-0000-0000-0002-000000000001', '77777777-0000-0000-0000-000000000002', 3, 1),
        ('88888888-0000-0000-0002-000000000002', '77777777-0000-0000-0000-000000000002', 1, 2),
        ('88888888-0000-0000-0002-000000000003', '77777777-0000-0000-0000-000000000002', 1, 3),
        ('88888888-0000-0000-0003-000000000001', '77777777-0000-0000-0000-000000000003', 6, 1),
        ('88888888-0000-0000-0003-000000000002', '77777777-0000-0000-0000-000000000003', 3, 2),
        ('88888888-0000-0000-0003-000000000003', '77777777-0000-0000-0000-000000000003', 1, 3),
        ('88888888-0000-0000-0004-000000000001', '77777777-0000-0000-0000-000000000004', 12, 1),
        ('88888888-0000-0000-0004-000000000002', '77777777-0000-0000-0000-000000000004', 5, 2),
        ('88888888-0000-0000-0004-000000000003', '77777777-0000-0000-0000-000000000004', 2, 3),
        ('88888888-0000-0000-0004-000000000004', '77777777-0000-0000-0000-000000000004', 1, 4),
        ('88888888-0000-0000-0005-000000000001', '77777777-0000-0000-0000-000000000005', 2, 1),
        ('88888888-0000-0000-0005-000000000002', '77777777-0000-0000-0000-000000000005', 2, 2),
        ('88888888-0000-0000-0005-000000000003', '77777777-0000-0000-0000-000000000005', 1, 3),
        ('88888888-0000-0000-0006-000000000001', '77777777-0000-0000-0000-000000000006', 1, 1),
        ('88888888-0000-0000-0007-000000000001', '77777777-0000-0000-0000-000000000007', 1, 1),
        ('88888888-0000-0000-0008-000000000001', '77777777-0000-0000-0000-000000000008', 4, 1),
        ('88888888-0000-0000-0008-000000000002', '77777777-0000-0000-0000-000000000008', 1, 2),
        ('88888888-0000-0000-0009-000000000001', '77777777-0000-0000-0000-000000000009', 3, 1),
        ('88888888-0000-0000-0009-000000000002', '77777777-0000-0000-0000-000000000009', 2, 2),
        ('88888888-0000-0000-0010-000000000001', '77777777-0000-0000-0000-000000000010', 3, 1),
        ('88888888-0000-0000-0011-000000000001', '77777777-0000-0000-0000-000000000011', 5, 1),
        ('88888888-0000-0000-0011-000000000002', '77777777-0000-0000-0000-000000000011', 1, 2)
     ) as s(id, pack_id, item_count, slot_order);

insert into pack_slot_rarity (pack_slot_id, rarity_id, weight_bp)
select cast(o.slot_id as uuid), r.rarity_id, o.weight_bp
from (values
        ('88888888-0000-0000-0001-000000000001', 'Common', 10000),
        ('88888888-0000-0000-0001-000000000002', 'Uncommon', 8000),
        ('88888888-0000-0000-0001-000000000002', 'Rare', 2000),
        ('88888888-0000-0000-0002-000000000001', 'Common', 10000),
        ('88888888-0000-0000-0002-000000000002', 'Uncommon', 10000),
        ('88888888-0000-0000-0002-000000000003', 'Rare', 7000),
        ('88888888-0000-0000-0002-000000000003', 'Holo Rare', 2500),
        ('88888888-0000-0000-0002-000000000003', 'Ultra Rare', 500),
        ('88888888-0000-0000-0003-000000000001', 'Common', 10000),
        ('88888888-0000-0000-0003-000000000002', 'Uncommon', 10000),
        ('88888888-0000-0000-0003-000000000003', 'Rare', 6500),
        ('88888888-0000-0000-0003-000000000003', 'Holo Rare', 2500),
        ('88888888-0000-0000-0003-000000000003', 'Ultra Rare', 800),
        ('88888888-0000-0000-0003-000000000003', 'Secret Rare', 200),
        ('88888888-0000-0000-0004-000000000001', 'Common', 10000),
        ('88888888-0000-0000-0004-000000000002', 'Uncommon', 10000),
        ('88888888-0000-0000-0004-000000000003', 'Rare', 10000),
        ('88888888-0000-0000-0004-000000000004', 'Holo Rare', 9000),
        ('88888888-0000-0000-0004-000000000004', 'Ultra Rare', 1000),
        ('88888888-0000-0000-0005-000000000001', 'Uncommon', 10000),
        ('88888888-0000-0000-0005-000000000002', 'Rare', 10000),
        ('88888888-0000-0000-0005-000000000003', 'Holo Rare', 7000),
        ('88888888-0000-0000-0005-000000000003', 'Ultra Rare', 2500),
        ('88888888-0000-0000-0005-000000000003', 'Secret Rare', 500),
        ('88888888-0000-0000-0006-000000000001', 'Ultra Rare', 8000),
        ('88888888-0000-0000-0006-000000000001', 'Secret Rare', 2000),
        ('88888888-0000-0000-0007-000000000001', 'Holo Rare', 10000),
        ('88888888-0000-0000-0008-000000000001', 'Common', 10000),
        ('88888888-0000-0000-0008-000000000002', 'Holo Rare', 10000),
        ('88888888-0000-0000-0009-000000000001', 'Uncommon', 10000),
        ('88888888-0000-0000-0009-000000000002', 'Rare', 10000),
        ('88888888-0000-0000-0010-000000000001', 'Common', 7000),
        ('88888888-0000-0000-0010-000000000001', 'Uncommon', 3000),
        ('88888888-0000-0000-0011-000000000001', 'Uncommon', 8000),
        ('88888888-0000-0000-0011-000000000001', 'Rare', 2000),
        ('88888888-0000-0000-0011-000000000002', 'Ultra Rare', 10000)
     ) as o(slot_id, rarity, weight_bp)
join rarity r on r.brand_id = '11111111-1111-1111-1111-111111111111' and r.name = o.rarity;

-- Publishing freezes what a pack can draw: the set's published templates of the rarities in its odds.
insert into pack_template (pack_definition_id, template_id, rarity_id)
select distinct d.pack_definition_id, t.template_id, t.rarity_id
from pack_definition d
join pack_slot s on s.pack_definition_id = d.pack_definition_id
join pack_slot_rarity o on o.pack_slot_id = s.pack_slot_id
join collectible_template t on t.collection_id = d.collection_id and t.rarity_id = o.rarity_id
     and t.publish_status = 'PUBLISHED'
where d.status = 'PUBLISHED' and cast(d.pack_definition_id as text) like '77777777-0000-0000-0000-%';
