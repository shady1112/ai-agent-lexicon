INSERT INTO dictionary_source (code, name, licence, homepage) VALUES
  ('wiktextract', 'Wiktionary via Wiktextract', 'CC BY-SA 4.0 (attribution + share-alike)', 'https://kaikki.org'),
  ('wordnet',     'Princeton WordNet',           'WordNet License (permissive, attribution)', 'https://wordnet.princeton.edu'),
  ('ecdict',      'ECDICT English-Chinese dictionary', 'MIT', 'https://github.com/skywind3000/ECDICT'),
  ('oxford-api',  'Oxford Dictionaries API (optional, licensed)', 'Commercial licence required; not bundled', 'https://developer.oxforddictionaries.com')
ON CONFLICT (code) DO NOTHING;
