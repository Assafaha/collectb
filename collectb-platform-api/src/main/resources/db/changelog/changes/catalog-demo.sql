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

-- The brand's rarity levels, lowest first (PK-24).
insert into rarity (rarity_id, brand_id, name, sort_order)
values
       ('66666666-0000-0000-0000-000000000001', '11111111-1111-1111-1111-111111111111', 'Common', 1),
       ('66666666-0000-0000-0000-000000000002', '11111111-1111-1111-1111-111111111111', 'Uncommon', 2),
       ('66666666-0000-0000-0000-000000000003', '11111111-1111-1111-1111-111111111111', 'Rare', 3),
       ('66666666-0000-0000-0000-000000000004', '11111111-1111-1111-1111-111111111111', 'Holo Rare', 4),
       ('66666666-0000-0000-0000-000000000005', '11111111-1111-1111-1111-111111111111', 'Ultra Rare', 5),
       ('66666666-0000-0000-0000-000000000006', '11111111-1111-1111-1111-111111111111', 'Secret Rare', 6);

insert into collectible_template (template_id, collection_id, media_asset_id, template_code, display_name, rarity_id,
                                  edition_size, metadata_schema_version, metadata_uri, metadata_hash, publish_status,
                                  traits, created_by_user_id, updated_by_user_id, reviewed_by_user_id, reviewed_at,
                                  review_comment, created_at, updated_at)
select '44444444-4444-4444-4444-444444444444',
       '22222222-2222-2222-2222-222222222222',
       '33333333-3333-3333-3333-333333333333',
       'CHARIZARD-004',
       'Charizard (4/102)',
       '66666666-0000-0000-0000-000000000004',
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

-- Artwork for the Kanto demo templates: one card scan per template under resources/dev-seed (Base Set, Jungle and
-- Fossil; Mew is the Wizards Black Star promo). The asset id ends in the Pokedex number. Each checksum and size
-- describes the bundled file (a test keeps them in sync). To change a template's art, replace its file and row.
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
        ('33333333-0000-0000-0000-000000000150', 'mewtwo-base1-010.png', 'c968b6e4b48d1b40d88e526518cb1d9a7bc409225abb24666ad10f296ea21cd3', 822887),
        ('33333333-0000-0000-0000-000000000001', 'bulbasaur-base1-044.png', '03d576a89e42972edf939d508cea50d8b1ec90c8ed54f21b401b55e779ef1fd8', 379217),
        ('33333333-0000-0000-0000-000000000002', 'ivysaur-base1-030.png', '842f0c6dca2b627212f5c9438cadd9e83dddfaf6575b15529cba96384d921d4b', 375666),
        ('33333333-0000-0000-0000-000000000004', 'charmander-base1-046.png', '6fdcdb23ec4d60c59b6420c0d09fdaef19cf3f5905e3093aaa440c53e1337d94', 380186),
        ('33333333-0000-0000-0000-000000000005', 'charmeleon-base1-024.png', '51a57f4136d158cbed81baeff23553fcab3e5d7cb9d63de9055c5491a5f78f85', 354763),
        ('33333333-0000-0000-0000-000000000007', 'squirtle-base1-063.png', '0e26ea92b61b76765daf64d939d5103a67be823c6d96a4fdd990d71a327b76fd', 370614),
        ('33333333-0000-0000-0000-000000000008', 'wartortle-base1-042.png', '0d02bb53bf9b115c7ae6e380691061094fceb983be67ed7b747f279a03e78776', 373016),
        ('33333333-0000-0000-0000-000000000010', 'caterpie-base1-045.png', '89dc635c61bcbab57ba12a67ec016b82c4c100fa600280131f1a071ddae68063', 388476),
        ('33333333-0000-0000-0000-000000000013', 'weedle-base1-069.png', '96e6fd4c437fb9ff543a8b7d849fd742d17e21a8b98b14db0d5a237beadd998a', 391843),
        ('33333333-0000-0000-0000-000000000016', 'pidgey-base1-057.png', '45fddc7204c4a51e55771f37cbcb04b998e708fc704e57dc271e7c2c317e0f0b', 407610),
        ('33333333-0000-0000-0000-000000000019', 'rattata-base1-061.png', 'a5f59246c75dd313aad48239f00421f906114e7905c7453dd62b33f230f624db', 362900),
        ('33333333-0000-0000-0000-000000000021', 'spearow-base2-062.png', 'cef8c2b653717d7a29ec2d6a3d7afc92b355b825614a369fc025f37628abcc4a', 391243),
        ('33333333-0000-0000-0000-000000000023', 'ekans-base3-046.png', '193a6c862419e24aaa48619f875038e5211d2bf8db38c009bfc469ab8b4943d1', 344576),
        ('33333333-0000-0000-0000-000000000026', 'raichu-base1-014.png', 'b9108ee602d3950ec19e11894a3bb2aa3abf277dac26c752fe06e8ecc2c73db2', 355951),
        ('33333333-0000-0000-0000-000000000027', 'sandshrew-base1-062.png', '6266cd1adbabcd1c4f5a3536e2cee00043e990c99cb23382ca8c9e80f9a2e49b', 419521),
        ('33333333-0000-0000-0000-000000000035', 'clefairy-base1-005.png', '218bcdef84190e545c0e7dbb35525ec82dc3cae5fb0b05dd02beab0638e9ee8d', 371717),
        ('33333333-0000-0000-0000-000000000036', 'clefable-base2-001.png', '66ec6a77a73700437d125895a468b85879f6d412f5eb78b50ec26125f6a0bc48', 366527),
        ('33333333-0000-0000-0000-000000000037', 'vulpix-base1-068.png', '8999a2fdc17dea8d5eb99dd2917e39c3d116eeaac0a913c62c7262885d2d46f1', 387924),
        ('33333333-0000-0000-0000-000000000038', 'ninetales-base1-012.png', '3ca947614fe134448edd800d7a2e524f503e09de8a6631683df8b565c072b1a7', 341853),
        ('33333333-0000-0000-0000-000000000039', 'jigglypuff-base2-054.png', '25e534022ca1f40332dac3077f8d32f599a6d77fae786909eee968c4137267bb', 357113),
        ('33333333-0000-0000-0000-000000000041', 'zubat-base3-057.png', '2cedfa03f6fdfbd7f4556f72298e132d28aa196f9c1d9f7a1b37bd58dce1b0ff', 361317),
        ('33333333-0000-0000-0000-000000000043', 'oddish-base2-058.png', '67a713b550e54c752e5326a30f7dda418717b33dbbf27b3d4f40e959704f4e07', 352275),
        ('33333333-0000-0000-0000-000000000046', 'paras-base2-059.png', '26111ead9d12738d1134405563611787cc5d4888c0fb21f3fc2d8069f60a7215', 338586),
        ('33333333-0000-0000-0000-000000000050', 'diglett-base1-047.png', '9b4d449413f853e7fe6a544d78c0876f13335e8d20e1a00435a57666f02cb43f', 391582),
        ('33333333-0000-0000-0000-000000000052', 'meowth-base2-056.png', 'a7a3bab1b3e9144e3dbe1ac2418700389103ddc7e4ed49a366ce05bc0f683c93', 384941),
        ('33333333-0000-0000-0000-000000000054', 'psyduck-base3-053.png', '604cb1561dfca920bb5fe089ef5bdc6e6e8f651578f341498dc15422ed9a2baa', 351674),
        ('33333333-0000-0000-0000-000000000058', 'growlithe-base1-028.png', '6bfa714ef7f2858fe898a006548ebaf739c9ae29bb11a51a90c65c6a8dec1021', 381605),
        ('33333333-0000-0000-0000-000000000059', 'arcanine-base1-023.png', '6d47c0f57089dc909cac99fbe568215f703c790ee6d7e5d7f024441e4c1dc400', 370536),
        ('33333333-0000-0000-0000-000000000060', 'poliwag-base1-059.png', 'e5909b0751c33f942d341b0cfa56c5c161d8922b2ab806c0cc02017426d6cc64', 386253),
        ('33333333-0000-0000-0000-000000000062', 'poliwrath-base1-013.png', '7a70c04c105d3ed765afd25e7b64b1f6166561ad6eeb1df8c6a5b68349d79485', 366111),
        ('33333333-0000-0000-0000-000000000063', 'abra-base1-043.png', 'd142f1a501229d6fdf96b1a07daec955fd70bf925a9c2abbf6b184c74fa4f579', 401885),
        ('33333333-0000-0000-0000-000000000064', 'kadabra-base1-032.png', 'd2a8f3da3377c012b81cff6a29255c7395da1d7ff002906542a701199823d1e2', 376596),
        ('33333333-0000-0000-0000-000000000065', 'alakazam-base1-001.png', '21b70b23bce04173435cd2ead7b6e7402e27329afd27a0ad58ec9f17855be28f', 385198),
        ('33333333-0000-0000-0000-000000000066', 'machop-base1-052.png', 'f8ef38560e57a0f417a47eaeec475857f9dce027dc57c7b46181536cda1f024a', 356724),
        ('33333333-0000-0000-0000-000000000067', 'machoke-base1-034.png', '1d3a41cba79a123e360107976037efaa71cbdea2d2758c351edc8943c91685ea', 413625),
        ('33333333-0000-0000-0000-000000000068', 'machamp-base1-008.png', '530f247c4170307192f7d26550526fdfc29fa9de1f1f80552e2e8c8730164651', 364969),
        ('33333333-0000-0000-0000-000000000069', 'bellsprout-base2-049.png', '3e23af12a9d07bc02b4e62ed8b7a784323d73d83adb84ba3eecc5ab921d1f0ac', 339120),
        ('33333333-0000-0000-0000-000000000072', 'tentacool-base3-056.png', 'fda16bd7f167f2486a3eb4f467b6f774732473ee6c2467ee0fa5acb7ebaa35f8', 351030),
        ('33333333-0000-0000-0000-000000000074', 'geodude-base3-047.png', '25f2e1a906b7e4bae5b071e4704f0471c69de53a3e91bd96d7e7a6631dd7c5e6', 393519),
        ('33333333-0000-0000-0000-000000000081', 'magnemite-base1-053.png', '70042f7f152a842ee759ae837039f841a8d5c35f3c81b23b8844a059dc7dde02', 397555),
        ('33333333-0000-0000-0000-000000000092', 'gastly-base1-050.png', '629b42e046ad6734a25c573f46a7c54d976f669acc10c5884c4afa3d3b30ccfc', 409571),
        ('33333333-0000-0000-0000-000000000093', 'haunter-base1-029.png', '08991545731377455f785a4f08e5626e5add64f76b7a8d81e5636555d8842abf', 394827),
        ('33333333-0000-0000-0000-000000000094', 'gengar-base3-005.png', 'ecc37ffc7a946f03047deb1ef0b8eb400549c744dd45445887b201475af1a934', 388313),
        ('33333333-0000-0000-0000-000000000123', 'scyther-base2-010.png', '15abae2a1457b84ebf4a5a9fda236cbc80904df407c5da150a26df4f634bc414', 350962),
        ('33333333-0000-0000-0000-000000000129', 'magikarp-base1-035.png', 'f274959f5d72d19d3a1050846f6ac90279ecf313f63d5f520b0c2979742a4946', 408651),
        ('33333333-0000-0000-0000-000000000130', 'gyarados-base1-006.png', '2ff7a6ca7011939b66a94e706a3d0bd58242010526094ca9c9bdfcf754f7ff41', 371415),
        ('33333333-0000-0000-0000-000000000131', 'lapras-base3-010.png', '9321c93a411dd1007ce4a7bd897603726fde3238985224674698f9363506e93b', 353518),
        ('33333333-0000-0000-0000-000000000133', 'eevee-base2-051.png', 'c1ef22ccd22435e0dbcfda5a6890ad1ef4d86323d033c4e422489f319d3c02c0', 371321),
        ('33333333-0000-0000-0000-000000000143', 'snorlax-base2-011.png', '0ada79e4803ed010dc90e9cb495f6a6b8c9faf4dde1cc61cb0d92aad3a719e17', 346073),
        ('33333333-0000-0000-0000-000000000144', 'articuno-base3-002.png', 'e3b2b3cda843b8fb7c597fcdf0a0ac80a22fd6656648622346af59afa3f01615', 398140),
        ('33333333-0000-0000-0000-000000000146', 'moltres-base3-012.png', '049a6a0ecf759dd2be791b369dac284c5b662b70e5dd498588cbe924b90f135e', 354599),
        ('33333333-0000-0000-0000-000000000147', 'dratini-base1-026.png', '3d057fd12ef92333ba409f838fd45299ffd6279f92de35339cfc39c7df604437', 366714),
        ('33333333-0000-0000-0000-000000000148', 'dragonair-base1-018.png', '56694274a5542818ceee7e422d6e54716f2deaccf289b338bb0c6335d0d2c7a3', 382634),
        ('33333333-0000-0000-0000-000000000149', 'dragonite-base3-004.png', 'd84ec69fe24fe073e7c7a8818e101716c6ee4eefedbff66939285bb8966d390c', 342211),
        ('33333333-0000-0000-0000-000000000151', 'mew-basep-008.png', 'dfe5c54ada05db871c35b04d60f7d78489f1275a1a63cd4fdda7875a34f197f8', 380710)
     ) as a(media_asset_id, file_name, checksum, file_size_bytes),
     platform_user u
where u.email = 'Satoshi@example.com';

insert into collectible_template (template_id, collection_id, media_asset_id, template_code, display_name, rarity_id,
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
       (select r.rarity_id from rarity r where r.brand_id = '11111111-1111-1111-1111-111111111111' and r.name = p.rarity),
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
