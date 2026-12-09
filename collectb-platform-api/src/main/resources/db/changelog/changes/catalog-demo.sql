-- Development sample catalog for the seeded Pokemon brand (see 007-seed-catalog-demo.xml).
-- Written by Satoshi (BRAND_ADMIN) and approved/published after review by the second brand admin,
-- so the independent-review rule holds for the seeded data too.
-- Fixed ids so DevSeedMediaUploader and the tests can find the rows.

-- Artwork: Charizard, Celebrations 4/102. storage_uri is the canonical s3://bucket/key form of an
-- object in the development bucket; checksum and size describe resources/dev-seed/cel25c-004.png
-- (a test keeps them in sync with the file).
insert into media_asset (media_asset_id, brand_id, asset_type, storage_uri, cdn_uri, content_type, checksum,
                         file_size_bytes, created_by_user_id, created_at)
select '33333333-3333-3333-3333-333333333333',
       '11111111-1111-1111-1111-111111111111',
       'ARTWORK',
       's3://collectb-dev-media/brands/11111111-1111-1111-1111-111111111111/media/33333333-3333-3333-3333-333333333333/cel25c-004.png',
       null,
       'image/png',
       '04d91a6572cff33e29d350d6cb85ced95affb9b9e51c04202eacc70f2622faf4',
       608186,
       u.user_id,
       now()
from platform_user u
where u.email = 'Satoshi@example.com';

insert into collection (collection_id, brand_id, collection_code, name, description, release_status,
                        created_by_user_id, updated_by_user_id, reviewed_by_user_id, reviewed_at, review_comment,
                        created_at, updated_at)
select '22222222-2222-2222-2222-222222222222',
       '11111111-1111-1111-1111-111111111111',
       'CELEBRATIONS-25',
       'Celebrations: 25th Anniversary',
       'Development sample collection for manual testing.',
       'PUBLISHED',
       author.user_id, author.user_id, reviewer.user_id, now(), 'Seeded sample, approved for manual testing.',
       now(), now()
from platform_user author, platform_user reviewer
where author.email = 'Satoshi@example.com' and reviewer.email = 'reviewer@example.com';

insert into collectible_template (template_id, collection_id, media_asset_id, template_code, display_name, rarity,
                                  edition_size, metadata_schema_version, metadata_uri, metadata_hash, publish_status,
                                  traits, created_by_user_id, updated_by_user_id, reviewed_by_user_id, reviewed_at,
                                  review_comment, created_at, updated_at)
select '44444444-4444-4444-4444-444444444444',
       '22222222-2222-2222-2222-222222222222',
       '33333333-3333-3333-3333-333333333333',
       'CHARIZARD-004',
       'Charizard (4/102)',
       'Holo Rare',
       1000,
       '1.0',
       'https://example.com/dev-seed/charizard-cel25c-004.json',
       null,
       'PUBLISHED',
       '{"Type": "Fire", "Stage": "Stage 2", "HP": "120", "Illustrator": "Mitsuhiro Arita", "Card number": "4/102"}'::jsonb,
       author.user_id, author.user_id, reviewer.user_id, now(), 'Seeded sample, approved for manual testing.',
       now(), now()
from platform_user author, platform_user reviewer
where author.email = 'Satoshi@example.com' and reviewer.email = 'reviewer@example.com';

-- Kanto demo set: 60 templates over six rarity levels, for building packs. Invented demo set, not a real
-- card release: HP and edition sizes are sample values. Template ids end in the Pokedex number.
insert into collection (collection_id, brand_id, collection_code, name, description, release_status,
                        created_by_user_id, updated_by_user_id, reviewed_by_user_id, reviewed_at, review_comment,
                        created_at, updated_at)
select '22222222-2222-2222-2222-222222222223',
       '11111111-1111-1111-1111-111111111111',
       'KANTO-DEMO',
       'Kanto Demo Set',
       'Development sample collection for building packs.',
       'PUBLISHED',
       author.user_id, author.user_id, reviewer.user_id, now(), 'Seeded sample, approved for manual testing.',
       now(), now()
from platform_user author, platform_user reviewer
where author.email = 'Satoshi@example.com' and reviewer.email = 'reviewer@example.com';

-- Artwork for the Kanto demo templates that have an image under resources/dev-seed (Base Set scans). The asset id
-- ends in the Pokedex number. Each checksum and size describes the bundled file (a test keeps them in sync).
-- Templates without an image keep media_asset_id null; add a row here and in the list below to give one artwork.
insert into media_asset (media_asset_id, brand_id, asset_type, storage_uri, cdn_uri, content_type, checksum,
                         file_size_bytes, created_by_user_id, created_at)
select cast(a.media_asset_id as uuid),
       '11111111-1111-1111-1111-111111111111',
       'ARTWORK',
       's3://collectb-dev-media/brands/11111111-1111-1111-1111-111111111111/media/' || a.media_asset_id || '/' || a.file_name,
       null,
       'image/png',
       a.checksum,
       a.file_size_bytes,
       u.user_id,
       now()
from (values
        ('33333333-0000-0000-0000-000000000003', 'venusaur-base1-015.png', 'bec64463c53fc6fd89da7dae73ee1295750aae5635c3abdc359d97c3231f2668', 825139),
        ('33333333-0000-0000-0000-000000000009', 'blastoise-base1-002.png', '8ec49f92aae56f35754958bfb3bc69557e3c8f354ad4ef1396f52422983c1a83', 916560),
        ('33333333-0000-0000-0000-000000000025', 'pikachu-base1-058.png', '535949e4b0cef7cd44eab7751a930b7d31e8951da5ef3e4251c7c581a1e9da5d', 877660),
        ('33333333-0000-0000-0000-000000000145', 'zapdos-base1-016.png', '843134930d80ce5f11a072f322e7b1b5f045531616eaaaec3facf41fe10c152e', 797398),
        ('33333333-0000-0000-0000-000000000150', 'mewtwo-base1-010.png', 'c968b6e4b48d1b40d88e526518cb1d9a7bc409225abb24666ad10f296ea21cd3', 822887)
     ) as a(media_asset_id, file_name, checksum, file_size_bytes),
     platform_user u
where u.email = 'Satoshi@example.com';

insert into collectible_template (template_id, collection_id, media_asset_id, template_code, display_name, rarity,
                                  edition_size, metadata_schema_version, metadata_uri, metadata_hash, publish_status,
                                  traits, created_by_user_id, updated_by_user_id, reviewed_by_user_id, reviewed_at,
                                  review_comment, created_at, updated_at)
select cast(p.template_id as uuid),
       '22222222-2222-2222-2222-222222222223',
       -- the template's own artwork row, else (Charizard) the Celebrations Charizard artwork
       case when p.dex = 6 then '33333333-3333-3333-3333-333333333333'
            else (select m.media_asset_id from media_asset m
                  where m.media_asset_id = cast('33333333-0000-0000-0000-' || lpad(cast(p.dex as text), 12, '0') as uuid)) end,
       upper(p.name) || '-' || lpad(cast(p.dex as text), 3, '0'),
       p.name,
       p.rarity,
       p.edition_size,
       '1.0',
       'https://example.com/dev-seed/kanto/' || lpad(cast(p.dex as text), 3, '0') || '.json',
       null,
       'PUBLISHED',
       jsonb_build_object('Type', p.type, 'Stage', p.stage, 'HP', cast(p.hp as text), 'Pokedex number', cast(p.dex as text)),
       author.user_id, author.user_id, reviewer.user_id, now(), 'Seeded sample, approved for manual testing.',
       now(), now()
from (values
        ('55555555-0000-0000-0000-000000000001', 1, 'Bulbasaur', 'Grass', 'Basic', 70, 'Uncommon', 500),
        ('55555555-0000-0000-0000-000000000002', 2, 'Ivysaur', 'Grass', 'Stage 1', 100, 'Uncommon', 500),
        ('55555555-0000-0000-0000-000000000003', 3, 'Venusaur', 'Grass', 'Stage 2', 170, 'Holo Rare', 100),
        ('55555555-0000-0000-0000-000000000004', 4, 'Charmander', 'Fire', 'Basic', 70, 'Uncommon', 500),
        ('55555555-0000-0000-0000-000000000005', 5, 'Charmeleon', 'Fire', 'Stage 1', 90, 'Uncommon', 500),
        ('55555555-0000-0000-0000-000000000006', 6, 'Charizard', 'Fire', 'Stage 2', 180, 'Secret Rare', 10),
        ('55555555-0000-0000-0000-000000000007', 7, 'Squirtle', 'Water', 'Basic', 70, 'Uncommon', 500),
        ('55555555-0000-0000-0000-000000000008', 8, 'Wartortle', 'Water', 'Stage 1', 90, 'Uncommon', 500),
        ('55555555-0000-0000-0000-000000000009', 9, 'Blastoise', 'Water', 'Stage 2', 170, 'Holo Rare', 100),
        ('55555555-0000-0000-0000-000000000010', 10, 'Caterpie', 'Grass', 'Basic', 50, 'Common', 1000),
        ('55555555-0000-0000-0000-000000000013', 13, 'Weedle', 'Grass', 'Basic', 50, 'Common', 1000),
        ('55555555-0000-0000-0000-000000000016', 16, 'Pidgey', 'Colorless', 'Basic', 60, 'Common', 1000),
        ('55555555-0000-0000-0000-000000000019', 19, 'Rattata', 'Colorless', 'Basic', 40, 'Common', 1000),
        ('55555555-0000-0000-0000-000000000021', 21, 'Spearow', 'Colorless', 'Basic', 50, 'Common', 1000),
        ('55555555-0000-0000-0000-000000000023', 23, 'Ekans', 'Darkness', 'Basic', 60, 'Common', 1000),
        ('55555555-0000-0000-0000-000000000025', 25, 'Pikachu', 'Lightning', 'Basic', 60, 'Uncommon', 500),
        ('55555555-0000-0000-0000-000000000026', 26, 'Raichu', 'Lightning', 'Stage 1', 110, 'Rare', 250),
        ('55555555-0000-0000-0000-000000000027', 27, 'Sandshrew', 'Fighting', 'Basic', 60, 'Common', 1000),
        ('55555555-0000-0000-0000-000000000035', 35, 'Clefairy', 'Psychic', 'Basic', 60, 'Uncommon', 500),
        ('55555555-0000-0000-0000-000000000036', 36, 'Clefable', 'Psychic', 'Stage 1', 100, 'Rare', 250),
        ('55555555-0000-0000-0000-000000000037', 37, 'Vulpix', 'Fire', 'Basic', 70, 'Uncommon', 500),
        ('55555555-0000-0000-0000-000000000038', 38, 'Ninetales', 'Fire', 'Stage 1', 110, 'Rare', 250),
        ('55555555-0000-0000-0000-000000000039', 39, 'Jigglypuff', 'Colorless', 'Basic', 70, 'Uncommon', 500),
        ('55555555-0000-0000-0000-000000000041', 41, 'Zubat', 'Darkness', 'Basic', 40, 'Common', 1000),
        ('55555555-0000-0000-0000-000000000043', 43, 'Oddish', 'Grass', 'Basic', 60, 'Common', 1000),
        ('55555555-0000-0000-0000-000000000046', 46, 'Paras', 'Grass', 'Basic', 60, 'Common', 1000),
        ('55555555-0000-0000-0000-000000000050', 50, 'Diglett', 'Fighting', 'Basic', 40, 'Common', 1000),
        ('55555555-0000-0000-0000-000000000052', 52, 'Meowth', 'Colorless', 'Basic', 60, 'Common', 1000),
        ('55555555-0000-0000-0000-000000000054', 54, 'Psyduck', 'Water', 'Basic', 70, 'Common', 1000),
        ('55555555-0000-0000-0000-000000000058', 58, 'Growlithe', 'Fire', 'Basic', 70, 'Uncommon', 500),
        ('55555555-0000-0000-0000-000000000059', 59, 'Arcanine', 'Fire', 'Stage 1', 140, 'Rare', 250),
        ('55555555-0000-0000-0000-000000000060', 60, 'Poliwag', 'Water', 'Basic', 60, 'Common', 1000),
        ('55555555-0000-0000-0000-000000000062', 62, 'Poliwrath', 'Water', 'Stage 2', 150, 'Rare', 250),
        ('55555555-0000-0000-0000-000000000063', 63, 'Abra', 'Psychic', 'Basic', 40, 'Common', 1000),
        ('55555555-0000-0000-0000-000000000064', 64, 'Kadabra', 'Psychic', 'Stage 1', 80, 'Uncommon', 500),
        ('55555555-0000-0000-0000-000000000065', 65, 'Alakazam', 'Psychic', 'Stage 2', 140, 'Holo Rare', 100),
        ('55555555-0000-0000-0000-000000000066', 66, 'Machop', 'Fighting', 'Basic', 70, 'Common', 1000),
        ('55555555-0000-0000-0000-000000000067', 67, 'Machoke', 'Fighting', 'Stage 1', 100, 'Uncommon', 500),
        ('55555555-0000-0000-0000-000000000068', 68, 'Machamp', 'Fighting', 'Stage 2', 160, 'Rare', 250),
        ('55555555-0000-0000-0000-000000000069', 69, 'Bellsprout', 'Grass', 'Basic', 50, 'Common', 1000),
        ('55555555-0000-0000-0000-000000000072', 72, 'Tentacool', 'Water', 'Basic', 60, 'Common', 1000),
        ('55555555-0000-0000-0000-000000000074', 74, 'Geodude', 'Fighting', 'Basic', 70, 'Common', 1000),
        ('55555555-0000-0000-0000-000000000081', 81, 'Magnemite', 'Lightning', 'Basic', 60, 'Common', 1000),
        ('55555555-0000-0000-0000-000000000092', 92, 'Gastly', 'Psychic', 'Basic', 40, 'Common', 1000),
        ('55555555-0000-0000-0000-000000000093', 93, 'Haunter', 'Psychic', 'Stage 1', 90, 'Uncommon', 500),
        ('55555555-0000-0000-0000-000000000094', 94, 'Gengar', 'Psychic', 'Stage 2', 140, 'Holo Rare', 100),
        ('55555555-0000-0000-0000-000000000123', 123, 'Scyther', 'Grass', 'Basic', 80, 'Rare', 250),
        ('55555555-0000-0000-0000-000000000129', 129, 'Magikarp', 'Water', 'Basic', 30, 'Common', 1000),
        ('55555555-0000-0000-0000-000000000130', 130, 'Gyarados', 'Water', 'Stage 1', 180, 'Holo Rare', 100),
        ('55555555-0000-0000-0000-000000000131', 131, 'Lapras', 'Water', 'Basic', 120, 'Rare', 250),
        ('55555555-0000-0000-0000-000000000133', 133, 'Eevee', 'Colorless', 'Basic', 60, 'Uncommon', 500),
        ('55555555-0000-0000-0000-000000000143', 143, 'Snorlax', 'Colorless', 'Basic', 150, 'Rare', 250),
        ('55555555-0000-0000-0000-000000000144', 144, 'Articuno', 'Water', 'Basic', 120, 'Ultra Rare', 50),
        ('55555555-0000-0000-0000-000000000145', 145, 'Zapdos', 'Lightning', 'Basic', 120, 'Ultra Rare', 50),
        ('55555555-0000-0000-0000-000000000146', 146, 'Moltres', 'Fire', 'Basic', 120, 'Ultra Rare', 50),
        ('55555555-0000-0000-0000-000000000147', 147, 'Dratini', 'Dragon', 'Basic', 70, 'Uncommon', 500),
        ('55555555-0000-0000-0000-000000000148', 148, 'Dragonair', 'Dragon', 'Stage 1', 100, 'Rare', 250),
        ('55555555-0000-0000-0000-000000000149', 149, 'Dragonite', 'Dragon', 'Stage 2', 170, 'Holo Rare', 100),
        ('55555555-0000-0000-0000-000000000150', 150, 'Mewtwo', 'Psychic', 'Basic', 130, 'Ultra Rare', 50),
        ('55555555-0000-0000-0000-000000000151', 151, 'Mew', 'Psychic', 'Basic', 60, 'Secret Rare', 10)
     ) as p(template_id, dex, name, type, stage, hp, rarity, edition_size),
     platform_user author, platform_user reviewer
where author.email = 'Satoshi@example.com' and reviewer.email = 'reviewer@example.com';

-- Seeded templates skip the approval step that normally provisions serials (D-01), so do it here.
insert into edition_serial (template_id, serial)
select t.template_id, g.serial
from collectible_template t
cross join lateral generate_series(1, t.edition_size) as g(serial)
where t.collection_id in ('22222222-2222-2222-2222-222222222222', '22222222-2222-2222-2222-222222222223');
