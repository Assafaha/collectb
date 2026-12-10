-- Demo Vault for the seeded collector (R-14). Nothing here went through issuance or a chain: ISSUED rows carry a
-- CONFIRMED mint only because the schema requires it. One row stays PENDING_ISSUANCE so the confirming state can be
-- seen. No registry entries: the authenticity hash is defined by the issuance flow (D-04).
-- ADC ids end in the Pokedex number of the template. The Celebrations Charizard is left unissued: ADC tests use it
-- as their scratch template.

insert into adc (adc_id, template_id, brand_id, initial_collector_id, serial, issuance_status, mint_status,
                 asset_status, issued_at, created_at, updated_at)
select cast(d.adc_id as uuid), t.template_id, c.brand_id, col.collector_id, d.serial,
       d.issuance_status, d.mint_status, 'ACTIVE',
       case when d.issuance_status = 'ISSUED' then now() - make_interval(days => d.days_ago) end,
       now() - make_interval(days => d.days_ago),
       now() - make_interval(days => d.days_ago)
from (values
        ('66666666-0000-0000-0000-000000000006', '55555555-0000-0000-0000-000000000006', 4, 'ISSUED', 'CONFIRMED', 30),
        ('66666666-0000-0000-0000-000000000016', '55555555-0000-0000-0000-000000000016', 218, 'ISSUED', 'CONFIRMED', 24),
        ('66666666-0000-0000-0000-000000000025', '55555555-0000-0000-0000-000000000025', 25, 'ISSUED', 'CONFIRMED', 20),
        ('66666666-0000-0000-0000-000000000133', '55555555-0000-0000-0000-000000000133', 87, 'ISSUED', 'CONFIRMED', 16),
        ('66666666-0000-0000-0000-000000000143', '55555555-0000-0000-0000-000000000143', 41, 'ISSUED', 'CONFIRMED', 12),
        ('66666666-0000-0000-0000-000000000149', '55555555-0000-0000-0000-000000000149', 12, 'ISSUED', 'CONFIRMED', 8),
        ('66666666-0000-0000-0000-000000000150', '55555555-0000-0000-0000-000000000150', 7, 'ISSUED', 'CONFIRMED', 5),
        ('66666666-0000-0000-0000-000000000151', '55555555-0000-0000-0000-000000000151', 3, 'ISSUED', 'CONFIRMED', 2),
        ('66666666-0000-0000-0000-000000000130', '55555555-0000-0000-0000-000000000130', 56, 'PENDING_ISSUANCE', 'SUBMITTED', 0)
     ) as d(adc_id, template_id, serial, issuance_status, mint_status, days_ago)
join collectible_template t on t.template_id = cast(d.template_id as uuid)
join collection c on c.collection_id = t.collection_id
cross join collector col
join platform_user u on u.user_id = col.user_id
where u.email = 'omri@example.com';

insert into ownership_record (adc_id, collector_id, acquisition_type, status, valid_from)
select a.adc_id, a.initial_collector_id, 'ISSUANCE', 'ACTIVE', a.created_at
from adc a
where cast(a.adc_id as text) like '66666666-0000-0000-0000-%';

-- Keep the serial pool consistent (D-01), so later issuance cannot hand out a serial these ADCs already hold.
update edition_serial s
set status = case when a.issuance_status = 'ISSUED' then 'CONFIRMED' else 'RESERVED' end,
    adc_id = a.adc_id,
    updated_at = now()
from adc a
where cast(a.adc_id as text) like '66666666-0000-0000-0000-%'
  and s.template_id = a.template_id
  and s.serial = a.serial;
