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
