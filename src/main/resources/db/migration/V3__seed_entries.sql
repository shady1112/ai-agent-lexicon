-- Seed entries generated from data/seed/seed-entries.jsonl by
-- scripts/etl/generate_seed_migration.py. Project-authored example
-- data (MIT); not a substitute for a full ECDICT/Wiktextract import.
INSERT INTO dictionary_source (code, name, licence, homepage) VALUES
  ('seed-demo', 'Project seed entries (example data)', 'MIT', NULL)
ON CONFLICT (code) DO NOTHING;

INSERT INTO dictionary_entry (source_id, headword, lemma, language, phonetic_uk, phonetic_us, frequency_rank)
SELECT id, 'serendipity', 'serendipity', 'en', 'ˌserənˈdɪpəti', 'ˌserənˈdɪpəti', 1 FROM dictionary_source WHERE code = 'seed-demo'
ON CONFLICT (source_id, headword, language) DO NOTHING;
INSERT INTO dictionary_sense (entry_id, part_of_speech, definition_en, definition_zh, example_en, synonyms, antonyms, collocations, sense_order)
SELECT e.id, 'noun', 'the luck of finding something valuable or pleasant by chance', '意外发现美好事物的运气；机缘巧合', 'Meeting her was pure serendipity.', '{"chance","luck"}', '{}', '{"pure serendipity"}', 0
FROM dictionary_entry e JOIN dictionary_source src ON src.id = e.source_id
WHERE src.code = 'seed-demo' AND e.headword = 'serendipity'
  AND NOT EXISTS (SELECT 1 FROM dictionary_sense s2 WHERE s2.entry_id = e.id AND s2.part_of_speech = 'noun' AND s2.definition_en = 'the luck of finding something valuable or pleasant by chance');
INSERT INTO dictionary_entry (source_id, headword, lemma, language, phonetic_uk, phonetic_us, frequency_rank)
SELECT id, 'resilient', 'resilient', 'en', 'rɪˈzɪliənt', 'rɪˈzɪliənt', 2 FROM dictionary_source WHERE code = 'seed-demo'
ON CONFLICT (source_id, headword, language) DO NOTHING;
INSERT INTO dictionary_sense (entry_id, part_of_speech, definition_en, definition_zh, example_en, synonyms, antonyms, collocations, sense_order)
SELECT e.id, 'adjective', 'able to recover quickly from difficulties', '有韧性的；能迅速恢复的', 'Children are often resilient after setbacks.', '{"tough","adaptable"}', '{"fragile"}', '{"resilient economy"}', 0
FROM dictionary_entry e JOIN dictionary_source src ON src.id = e.source_id
WHERE src.code = 'seed-demo' AND e.headword = 'resilient'
  AND NOT EXISTS (SELECT 1 FROM dictionary_sense s2 WHERE s2.entry_id = e.id AND s2.part_of_speech = 'adjective' AND s2.definition_en = 'able to recover quickly from difficulties');
INSERT INTO word_form (form, lemma, language, form_type) VALUES ('resilience', 'resilient', 'en', 'derived noun') ON CONFLICT (form, lemma, language) DO NOTHING;
INSERT INTO dictionary_entry (source_id, headword, lemma, language, phonetic_uk, phonetic_us, frequency_rank)
SELECT id, 'run', 'run', 'en', 'rʌn', 'rʌn', 3 FROM dictionary_source WHERE code = 'seed-demo'
ON CONFLICT (source_id, headword, language) DO NOTHING;
INSERT INTO dictionary_sense (entry_id, part_of_speech, definition_en, definition_zh, example_en, synonyms, antonyms, collocations, sense_order)
SELECT e.id, 'verb', 'to move fast on foot; to operate or manage something', '跑；运行；经营', 'She runs every morning.', '{"jog","operate"}', '{"walk"}', '{"run a business","run out of"}', 0
FROM dictionary_entry e JOIN dictionary_source src ON src.id = e.source_id
WHERE src.code = 'seed-demo' AND e.headword = 'run'
  AND NOT EXISTS (SELECT 1 FROM dictionary_sense s2 WHERE s2.entry_id = e.id AND s2.part_of_speech = 'verb' AND s2.definition_en = 'to move fast on foot; to operate or manage something');
INSERT INTO word_form (form, lemma, language, form_type) VALUES ('ran', 'run', 'en', 'past') ON CONFLICT (form, lemma, language) DO NOTHING;
INSERT INTO word_form (form, lemma, language, form_type) VALUES ('running', 'run', 'en', 'present participle') ON CONFLICT (form, lemma, language) DO NOTHING;
INSERT INTO word_form (form, lemma, language, form_type) VALUES ('runs', 'run', 'en', 'third person singular') ON CONFLICT (form, lemma, language) DO NOTHING;
INSERT INTO dictionary_entry (source_id, headword, lemma, language, phonetic_uk, phonetic_us, frequency_rank)
SELECT id, 'child', 'child', 'en', 'tʃaɪld', 'tʃaɪld', 4 FROM dictionary_source WHERE code = 'seed-demo'
ON CONFLICT (source_id, headword, language) DO NOTHING;
INSERT INTO dictionary_sense (entry_id, part_of_speech, definition_en, definition_zh, example_en, synonyms, antonyms, collocations, sense_order)
SELECT e.id, 'noun', 'a young human being', '孩子；儿童', 'The child is reading a book.', '{"kid"}', '{}', '{"only child"}', 0
FROM dictionary_entry e JOIN dictionary_source src ON src.id = e.source_id
WHERE src.code = 'seed-demo' AND e.headword = 'child'
  AND NOT EXISTS (SELECT 1 FROM dictionary_sense s2 WHERE s2.entry_id = e.id AND s2.part_of_speech = 'noun' AND s2.definition_en = 'a young human being');
INSERT INTO word_form (form, lemma, language, form_type) VALUES ('children', 'child', 'en', 'plural') ON CONFLICT (form, lemma, language) DO NOTHING;
INSERT INTO dictionary_entry (source_id, headword, lemma, language, phonetic_uk, phonetic_us, frequency_rank)
SELECT id, 'study', 'study', 'en', 'ˈstʌdi', 'ˈstʌdi', 5 FROM dictionary_source WHERE code = 'seed-demo'
ON CONFLICT (source_id, headword, language) DO NOTHING;
INSERT INTO dictionary_sense (entry_id, part_of_speech, definition_en, definition_zh, example_en, synonyms, antonyms, collocations, sense_order)
SELECT e.id, 'verb', 'to learn about a subject by reading or practice', '学习；研究', 'He studies English every day.', '{"learn","research"}', '{}', '{"study hard"}', 0
FROM dictionary_entry e JOIN dictionary_source src ON src.id = e.source_id
WHERE src.code = 'seed-demo' AND e.headword = 'study'
  AND NOT EXISTS (SELECT 1 FROM dictionary_sense s2 WHERE s2.entry_id = e.id AND s2.part_of_speech = 'verb' AND s2.definition_en = 'to learn about a subject by reading or practice');
INSERT INTO word_form (form, lemma, language, form_type) VALUES ('studies', 'study', 'en', 'third person singular') ON CONFLICT (form, lemma, language) DO NOTHING;
INSERT INTO word_form (form, lemma, language, form_type) VALUES ('studied', 'study', 'en', 'past') ON CONFLICT (form, lemma, language) DO NOTHING;
INSERT INTO word_form (form, lemma, language, form_type) VALUES ('studying', 'study', 'en', 'present participle') ON CONFLICT (form, lemma, language) DO NOTHING;
INSERT INTO dictionary_entry (source_id, headword, lemma, language, phonetic_uk, phonetic_us, frequency_rank)
SELECT id, 'bank', 'bank', 'en', 'bæŋk', 'bæŋk', 6 FROM dictionary_source WHERE code = 'seed-demo'
ON CONFLICT (source_id, headword, language) DO NOTHING;
INSERT INTO dictionary_sense (entry_id, part_of_speech, definition_en, definition_zh, example_en, synonyms, antonyms, collocations, sense_order)
SELECT e.id, 'noun', 'a financial institution; the land beside a river', '银行；河岸', 'We sat on the river bank.', '{}', '{}', '{"river bank","bank account"}', 0
FROM dictionary_entry e JOIN dictionary_source src ON src.id = e.source_id
WHERE src.code = 'seed-demo' AND e.headword = 'bank'
  AND NOT EXISTS (SELECT 1 FROM dictionary_sense s2 WHERE s2.entry_id = e.id AND s2.part_of_speech = 'noun' AND s2.definition_en = 'a financial institution; the land beside a river');
INSERT INTO word_form (form, lemma, language, form_type) VALUES ('banks', 'bank', 'en', 'plural') ON CONFLICT (form, lemma, language) DO NOTHING;
INSERT INTO dictionary_entry (source_id, headword, lemma, language, phonetic_uk, phonetic_us, frequency_rank)
SELECT id, 'happy', 'happy', 'en', 'ˈhæpi', 'ˈhæpi', 7 FROM dictionary_source WHERE code = 'seed-demo'
ON CONFLICT (source_id, headword, language) DO NOTHING;
INSERT INTO dictionary_sense (entry_id, part_of_speech, definition_en, definition_zh, example_en, synonyms, antonyms, collocations, sense_order)
SELECT e.id, 'adjective', 'feeling pleasure or contentment', '快乐的；满意的', 'I am happy to help.', '{"glad","pleased"}', '{"sad"}', '{"happy birthday"}', 0
FROM dictionary_entry e JOIN dictionary_source src ON src.id = e.source_id
WHERE src.code = 'seed-demo' AND e.headword = 'happy'
  AND NOT EXISTS (SELECT 1 FROM dictionary_sense s2 WHERE s2.entry_id = e.id AND s2.part_of_speech = 'adjective' AND s2.definition_en = 'feeling pleasure or contentment');
INSERT INTO word_form (form, lemma, language, form_type) VALUES ('happier', 'happy', 'en', 'comparative') ON CONFLICT (form, lemma, language) DO NOTHING;
INSERT INTO word_form (form, lemma, language, form_type) VALUES ('happiest', 'happy', 'en', 'superlative') ON CONFLICT (form, lemma, language) DO NOTHING;
INSERT INTO word_form (form, lemma, language, form_type) VALUES ('happiness', 'happy', 'en', 'derived noun') ON CONFLICT (form, lemma, language) DO NOTHING;
INSERT INTO dictionary_entry (source_id, headword, lemma, language, phonetic_uk, phonetic_us, frequency_rank)
SELECT id, 'make', 'make', 'en', 'meɪk', 'meɪk', 8 FROM dictionary_source WHERE code = 'seed-demo'
ON CONFLICT (source_id, headword, language) DO NOTHING;
INSERT INTO dictionary_sense (entry_id, part_of_speech, definition_en, definition_zh, example_en, synonyms, antonyms, collocations, sense_order)
SELECT e.id, 'verb', 'to create or produce something; to cause something to happen', '制作；使发生', 'Make a decision today.', '{"create","produce"}', '{"break"}', '{"make a decision","make progress"}', 0
FROM dictionary_entry e JOIN dictionary_source src ON src.id = e.source_id
WHERE src.code = 'seed-demo' AND e.headword = 'make'
  AND NOT EXISTS (SELECT 1 FROM dictionary_sense s2 WHERE s2.entry_id = e.id AND s2.part_of_speech = 'verb' AND s2.definition_en = 'to create or produce something; to cause something to happen');
INSERT INTO word_form (form, lemma, language, form_type) VALUES ('made', 'make', 'en', 'past') ON CONFLICT (form, lemma, language) DO NOTHING;
INSERT INTO word_form (form, lemma, language, form_type) VALUES ('making', 'make', 'en', 'present participle') ON CONFLICT (form, lemma, language) DO NOTHING;
INSERT INTO word_form (form, lemma, language, form_type) VALUES ('makes', 'make', 'en', 'third person singular') ON CONFLICT (form, lemma, language) DO NOTHING;
INSERT INTO dictionary_entry (source_id, headword, lemma, language, phonetic_uk, phonetic_us, frequency_rank)
SELECT id, 'philosophy', 'philosophy', 'en', 'fɪˈlɒsəfi', 'fɪˈlɒsəfi', 9 FROM dictionary_source WHERE code = 'seed-demo'
ON CONFLICT (source_id, headword, language) DO NOTHING;
INSERT INTO dictionary_sense (entry_id, part_of_speech, definition_en, definition_zh, example_en, synonyms, antonyms, collocations, sense_order)
SELECT e.id, 'noun', 'the study of fundamental questions about existence, knowledge and values', '哲学', 'She studied philosophy at university.', '{}', '{}', '{"philosophy of science"}', 0
FROM dictionary_entry e JOIN dictionary_source src ON src.id = e.source_id
WHERE src.code = 'seed-demo' AND e.headword = 'philosophy'
  AND NOT EXISTS (SELECT 1 FROM dictionary_sense s2 WHERE s2.entry_id = e.id AND s2.part_of_speech = 'noun' AND s2.definition_en = 'the study of fundamental questions about existence, knowledge and values');
INSERT INTO word_form (form, lemma, language, form_type) VALUES ('philosophies', 'philosophy', 'en', 'plural') ON CONFLICT (form, lemma, language) DO NOTHING;
INSERT INTO word_form (form, lemma, language, form_type) VALUES ('philosopher', 'philosophy', 'en', 'derived noun') ON CONFLICT (form, lemma, language) DO NOTHING;
INSERT INTO dictionary_entry (source_id, headword, lemma, language, phonetic_uk, phonetic_us, frequency_rank)
SELECT id, 'receive', 'receive', 'en', 'rɪˈsiːv', 'rɪˈsiːv', 10 FROM dictionary_source WHERE code = 'seed-demo'
ON CONFLICT (source_id, headword, language) DO NOTHING;
INSERT INTO dictionary_sense (entry_id, part_of_speech, definition_en, definition_zh, example_en, synonyms, antonyms, collocations, sense_order)
SELECT e.id, 'verb', 'to get something that is given or sent to you', '收到；接收', 'Did you receive my email?', '{"get","obtain"}', '{"send"}', '{"receive a message"}', 0
FROM dictionary_entry e JOIN dictionary_source src ON src.id = e.source_id
WHERE src.code = 'seed-demo' AND e.headword = 'receive'
  AND NOT EXISTS (SELECT 1 FROM dictionary_sense s2 WHERE s2.entry_id = e.id AND s2.part_of_speech = 'verb' AND s2.definition_en = 'to get something that is given or sent to you');
INSERT INTO word_form (form, lemma, language, form_type) VALUES ('received', 'receive', 'en', 'past') ON CONFLICT (form, lemma, language) DO NOTHING;
INSERT INTO word_form (form, lemma, language, form_type) VALUES ('receiving', 'receive', 'en', 'present participle') ON CONFLICT (form, lemma, language) DO NOTHING;
INSERT INTO word_form (form, lemma, language, form_type) VALUES ('receives', 'receive', 'en', 'third person singular') ON CONFLICT (form, lemma, language) DO NOTHING;
INSERT INTO dictionary_entry (source_id, headword, lemma, language, phonetic_uk, phonetic_us, frequency_rank)
SELECT id, 'ephemeral', 'ephemeral', 'en', 'ɪˈfemərəl', 'ɪˈfemərəl', 11 FROM dictionary_source WHERE code = 'seed-demo'
ON CONFLICT (source_id, headword, language) DO NOTHING;
INSERT INTO dictionary_sense (entry_id, part_of_speech, definition_en, definition_zh, example_en, synonyms, antonyms, collocations, sense_order)
SELECT e.id, 'adjective', 'lasting for a very short time', '短暂的；转瞬即逝的', 'Fame can be ephemeral.', '{"short-lived","fleeting"}', '{"permanent"}', '{"ephemeral beauty"}', 0
FROM dictionary_entry e JOIN dictionary_source src ON src.id = e.source_id
WHERE src.code = 'seed-demo' AND e.headword = 'ephemeral'
  AND NOT EXISTS (SELECT 1 FROM dictionary_sense s2 WHERE s2.entry_id = e.id AND s2.part_of_speech = 'adjective' AND s2.definition_en = 'lasting for a very short time');
INSERT INTO dictionary_entry (source_id, headword, lemma, language, phonetic_uk, phonetic_us, frequency_rank)
SELECT id, 'ambiguous', 'ambiguous', 'en', 'æmˈbɪɡjuəs', 'æmˈbɪɡjuəs', 12 FROM dictionary_source WHERE code = 'seed-demo'
ON CONFLICT (source_id, headword, language) DO NOTHING;
INSERT INTO dictionary_sense (entry_id, part_of_speech, definition_en, definition_zh, example_en, synonyms, antonyms, collocations, sense_order)
SELECT e.id, 'adjective', 'open to more than one interpretation; unclear', '模棱两可的；含糊的', 'His answer was ambiguous.', '{"unclear","vague"}', '{"clear"}', '{"ambiguous statement"}', 0
FROM dictionary_entry e JOIN dictionary_source src ON src.id = e.source_id
WHERE src.code = 'seed-demo' AND e.headword = 'ambiguous'
  AND NOT EXISTS (SELECT 1 FROM dictionary_sense s2 WHERE s2.entry_id = e.id AND s2.part_of_speech = 'adjective' AND s2.definition_en = 'open to more than one interpretation; unclear');
INSERT INTO word_form (form, lemma, language, form_type) VALUES ('ambiguity', 'ambiguous', 'en', 'derived noun') ON CONFLICT (form, lemma, language) DO NOTHING;
INSERT INTO dictionary_entry (source_id, headword, lemma, language, phonetic_uk, phonetic_us, frequency_rank)
SELECT id, 'candid', 'candid', 'en', 'ˈkændɪd', 'ˈkændɪd', 13 FROM dictionary_source WHERE code = 'seed-demo'
ON CONFLICT (source_id, headword, language) DO NOTHING;
INSERT INTO dictionary_sense (entry_id, part_of_speech, definition_en, definition_zh, example_en, synonyms, antonyms, collocations, sense_order)
SELECT e.id, 'adjective', 'honest and direct in expressing opinions', '坦率的；直言的', 'She gave a candid interview.', '{"frank","honest"}', '{"evasive"}', '{"candid conversation"}', 0
FROM dictionary_entry e JOIN dictionary_source src ON src.id = e.source_id
WHERE src.code = 'seed-demo' AND e.headword = 'candid'
  AND NOT EXISTS (SELECT 1 FROM dictionary_sense s2 WHERE s2.entry_id = e.id AND s2.part_of_speech = 'adjective' AND s2.definition_en = 'honest and direct in expressing opinions');
INSERT INTO dictionary_entry (source_id, headword, lemma, language, phonetic_uk, phonetic_us, frequency_rank)
SELECT id, 'diligent', 'diligent', 'en', 'ˈdɪlɪdʒənt', 'ˈdɪlɪdʒənt', 14 FROM dictionary_source WHERE code = 'seed-demo'
ON CONFLICT (source_id, headword, language) DO NOTHING;
INSERT INTO dictionary_sense (entry_id, part_of_speech, definition_en, definition_zh, example_en, synonyms, antonyms, collocations, sense_order)
SELECT e.id, 'adjective', 'working carefully and with effort', '勤奋的；用功的', 'A diligent student reviews daily.', '{"hardworking"}', '{"lazy"}', '{"diligent worker"}', 0
FROM dictionary_entry e JOIN dictionary_source src ON src.id = e.source_id
WHERE src.code = 'seed-demo' AND e.headword = 'diligent'
  AND NOT EXISTS (SELECT 1 FROM dictionary_sense s2 WHERE s2.entry_id = e.id AND s2.part_of_speech = 'adjective' AND s2.definition_en = 'working carefully and with effort');
INSERT INTO word_form (form, lemma, language, form_type) VALUES ('diligence', 'diligent', 'en', 'derived noun') ON CONFLICT (form, lemma, language) DO NOTHING;
INSERT INTO dictionary_entry (source_id, headword, lemma, language, phonetic_uk, phonetic_us, frequency_rank)
SELECT id, 'elaborate', 'elaborate', 'en', 'ɪˈlæbərət', 'ɪˈlæbərət', 15 FROM dictionary_source WHERE code = 'seed-demo'
ON CONFLICT (source_id, headword, language) DO NOTHING;
INSERT INTO dictionary_sense (entry_id, part_of_speech, definition_en, definition_zh, example_en, synonyms, antonyms, collocations, sense_order)
SELECT e.id, 'adjective', 'detailed and complicated in design or planning', '详尽的；精心制作的', 'They made elaborate plans.', '{"detailed","complex"}', '{"simple"}', '{"elaborate plan"}', 0
FROM dictionary_entry e JOIN dictionary_source src ON src.id = e.source_id
WHERE src.code = 'seed-demo' AND e.headword = 'elaborate'
  AND NOT EXISTS (SELECT 1 FROM dictionary_sense s2 WHERE s2.entry_id = e.id AND s2.part_of_speech = 'adjective' AND s2.definition_en = 'detailed and complicated in design or planning');
INSERT INTO word_form (form, lemma, language, form_type) VALUES ('elaborated', 'elaborate', 'en', 'past') ON CONFLICT (form, lemma, language) DO NOTHING;
INSERT INTO dictionary_entry (source_id, headword, lemma, language, phonetic_uk, phonetic_us, frequency_rank)
SELECT id, 'fragile', 'fragile', 'en', 'ˈfrædʒaɪl', 'ˈfrædʒaɪl', 16 FROM dictionary_source WHERE code = 'seed-demo'
ON CONFLICT (source_id, headword, language) DO NOTHING;
INSERT INTO dictionary_sense (entry_id, part_of_speech, definition_en, definition_zh, example_en, synonyms, antonyms, collocations, sense_order)
SELECT e.id, 'adjective', 'easily broken or damaged', '易碎的；脆弱的', 'Handle the fragile glass carefully.', '{"delicate"}', '{"sturdy"}', '{"fragile economy"}', 0
FROM dictionary_entry e JOIN dictionary_source src ON src.id = e.source_id
WHERE src.code = 'seed-demo' AND e.headword = 'fragile'
  AND NOT EXISTS (SELECT 1 FROM dictionary_sense s2 WHERE s2.entry_id = e.id AND s2.part_of_speech = 'adjective' AND s2.definition_en = 'easily broken or damaged');
INSERT INTO dictionary_entry (source_id, headword, lemma, language, phonetic_uk, phonetic_us, frequency_rank)
SELECT id, 'genuine', 'genuine', 'en', 'ˈdʒenjuɪn', 'ˈdʒenjuɪn', 17 FROM dictionary_source WHERE code = 'seed-demo'
ON CONFLICT (source_id, headword, language) DO NOTHING;
INSERT INTO dictionary_sense (entry_id, part_of_speech, definition_en, definition_zh, example_en, synonyms, antonyms, collocations, sense_order)
SELECT e.id, 'adjective', 'real and sincere, not fake', '真正的；真诚的', 'She showed genuine interest.', '{"authentic","sincere"}', '{"fake"}', '{"genuine interest"}', 0
FROM dictionary_entry e JOIN dictionary_source src ON src.id = e.source_id
WHERE src.code = 'seed-demo' AND e.headword = 'genuine'
  AND NOT EXISTS (SELECT 1 FROM dictionary_sense s2 WHERE s2.entry_id = e.id AND s2.part_of_speech = 'adjective' AND s2.definition_en = 'real and sincere, not fake');
INSERT INTO dictionary_entry (source_id, headword, lemma, language, phonetic_uk, phonetic_us, frequency_rank)
SELECT id, 'humble', 'humble', 'en', 'ˈhʌmbl', 'ˈhʌmbl', 18 FROM dictionary_source WHERE code = 'seed-demo'
ON CONFLICT (source_id, headword, language) DO NOTHING;
INSERT INTO dictionary_sense (entry_id, part_of_speech, definition_en, definition_zh, example_en, synonyms, antonyms, collocations, sense_order)
SELECT e.id, 'adjective', 'not proud; modest about one''s achievements', '谦逊的', 'He remained humble despite success.', '{"modest"}', '{"arrogant"}', '{"humble beginnings"}', 0
FROM dictionary_entry e JOIN dictionary_source src ON src.id = e.source_id
WHERE src.code = 'seed-demo' AND e.headword = 'humble'
  AND NOT EXISTS (SELECT 1 FROM dictionary_sense s2 WHERE s2.entry_id = e.id AND s2.part_of_speech = 'adjective' AND s2.definition_en = 'not proud; modest about one''s achievements');
INSERT INTO dictionary_entry (source_id, headword, lemma, language, phonetic_uk, phonetic_us, frequency_rank)
SELECT id, 'inevitable', 'inevitable', 'en', 'ɪnˈevɪtəbl', 'ɪnˈevɪtəbl', 19 FROM dictionary_source WHERE code = 'seed-demo'
ON CONFLICT (source_id, headword, language) DO NOTHING;
INSERT INTO dictionary_sense (entry_id, part_of_speech, definition_en, definition_zh, example_en, synonyms, antonyms, collocations, sense_order)
SELECT e.id, 'adjective', 'certain to happen and impossible to avoid', '不可避免的', 'Change is inevitable.', '{"unavoidable"}', '{"avoidable"}', '{"inevitable result"}', 0
FROM dictionary_entry e JOIN dictionary_source src ON src.id = e.source_id
WHERE src.code = 'seed-demo' AND e.headword = 'inevitable'
  AND NOT EXISTS (SELECT 1 FROM dictionary_sense s2 WHERE s2.entry_id = e.id AND s2.part_of_speech = 'adjective' AND s2.definition_en = 'certain to happen and impossible to avoid');
INSERT INTO word_form (form, lemma, language, form_type) VALUES ('inevitably', 'inevitable', 'en', 'adverb') ON CONFLICT (form, lemma, language) DO NOTHING;
INSERT INTO dictionary_entry (source_id, headword, lemma, language, phonetic_uk, phonetic_us, frequency_rank)
SELECT id, 'journey', 'journey', 'en', 'ˈdʒɜːni', 'ˈdʒɜːni', 20 FROM dictionary_source WHERE code = 'seed-demo'
ON CONFLICT (source_id, headword, language) DO NOTHING;
INSERT INTO dictionary_sense (entry_id, part_of_speech, definition_en, definition_zh, example_en, synonyms, antonyms, collocations, sense_order)
SELECT e.id, 'noun', 'an act of travelling from one place to another; a long process', '旅程；历程', 'Learning is a long journey.', '{"trip","voyage"}', '{}', '{"long journey"}', 0
FROM dictionary_entry e JOIN dictionary_source src ON src.id = e.source_id
WHERE src.code = 'seed-demo' AND e.headword = 'journey'
  AND NOT EXISTS (SELECT 1 FROM dictionary_sense s2 WHERE s2.entry_id = e.id AND s2.part_of_speech = 'noun' AND s2.definition_en = 'an act of travelling from one place to another; a long process');
INSERT INTO word_form (form, lemma, language, form_type) VALUES ('journeys', 'journey', 'en', 'plural') ON CONFLICT (form, lemma, language) DO NOTHING;
INSERT INTO dictionary_entry (source_id, headword, lemma, language, phonetic_uk, phonetic_us, frequency_rank)
SELECT id, 'knowledge', 'knowledge', 'en', 'ˈnɒlɪdʒ', 'ˈnɒlɪdʒ', 21 FROM dictionary_source WHERE code = 'seed-demo'
ON CONFLICT (source_id, headword, language) DO NOTHING;
INSERT INTO dictionary_sense (entry_id, part_of_speech, definition_en, definition_zh, example_en, synonyms, antonyms, collocations, sense_order)
SELECT e.id, 'noun', 'information and understanding gained through learning or experience', '知识；学问', 'Knowledge grows when shared.', '{"understanding"}', '{}', '{"gain knowledge"}', 0
FROM dictionary_entry e JOIN dictionary_source src ON src.id = e.source_id
WHERE src.code = 'seed-demo' AND e.headword = 'knowledge'
  AND NOT EXISTS (SELECT 1 FROM dictionary_sense s2 WHERE s2.entry_id = e.id AND s2.part_of_speech = 'noun' AND s2.definition_en = 'information and understanding gained through learning or experience');
INSERT INTO dictionary_entry (source_id, headword, lemma, language, phonetic_uk, phonetic_us, frequency_rank)
SELECT id, 'language', 'language', 'en', 'ˈlæŋɡwɪdʒ', 'ˈlæŋɡwɪdʒ', 22 FROM dictionary_source WHERE code = 'seed-demo'
ON CONFLICT (source_id, headword, language) DO NOTHING;
INSERT INTO dictionary_sense (entry_id, part_of_speech, definition_en, definition_zh, example_en, synonyms, antonyms, collocations, sense_order)
SELECT e.id, 'noun', 'a system of words used to communicate', '语言', 'English is a global language.', '{}', '{}', '{"foreign language"}', 0
FROM dictionary_entry e JOIN dictionary_source src ON src.id = e.source_id
WHERE src.code = 'seed-demo' AND e.headword = 'language'
  AND NOT EXISTS (SELECT 1 FROM dictionary_sense s2 WHERE s2.entry_id = e.id AND s2.part_of_speech = 'noun' AND s2.definition_en = 'a system of words used to communicate');
INSERT INTO word_form (form, lemma, language, form_type) VALUES ('languages', 'language', 'en', 'plural') ON CONFLICT (form, lemma, language) DO NOTHING;
INSERT INTO dictionary_entry (source_id, headword, lemma, language, phonetic_uk, phonetic_us, frequency_rank)
SELECT id, 'memory', 'memory', 'en', 'ˈmeməri', 'ˈmeməri', 23 FROM dictionary_source WHERE code = 'seed-demo'
ON CONFLICT (source_id, headword, language) DO NOTHING;
INSERT INTO dictionary_sense (entry_id, part_of_speech, definition_en, definition_zh, example_en, synonyms, antonyms, collocations, sense_order)
SELECT e.id, 'noun', 'the ability to remember; something remembered', '记忆；回忆', 'I have a good memory for names.', '{"recollection"}', '{}', '{"in memory of"}', 0
FROM dictionary_entry e JOIN dictionary_source src ON src.id = e.source_id
WHERE src.code = 'seed-demo' AND e.headword = 'memory'
  AND NOT EXISTS (SELECT 1 FROM dictionary_sense s2 WHERE s2.entry_id = e.id AND s2.part_of_speech = 'noun' AND s2.definition_en = 'the ability to remember; something remembered');
INSERT INTO word_form (form, lemma, language, form_type) VALUES ('memories', 'memory', 'en', 'plural') ON CONFLICT (form, lemma, language) DO NOTHING;
INSERT INTO dictionary_entry (source_id, headword, lemma, language, phonetic_uk, phonetic_us, frequency_rank)
SELECT id, 'negotiate', 'negotiate', 'en', 'nɪˈɡəʊʃieɪt', 'nɪˈɡəʊʃieɪt', 24 FROM dictionary_source WHERE code = 'seed-demo'
ON CONFLICT (source_id, headword, language) DO NOTHING;
INSERT INTO dictionary_sense (entry_id, part_of_speech, definition_en, definition_zh, example_en, synonyms, antonyms, collocations, sense_order)
SELECT e.id, 'verb', 'to discuss something in order to reach an agreement', '谈判；协商', 'They negotiated a new contract.', '{"bargain"}', '{}', '{"negotiate a deal"}', 0
FROM dictionary_entry e JOIN dictionary_source src ON src.id = e.source_id
WHERE src.code = 'seed-demo' AND e.headword = 'negotiate'
  AND NOT EXISTS (SELECT 1 FROM dictionary_sense s2 WHERE s2.entry_id = e.id AND s2.part_of_speech = 'verb' AND s2.definition_en = 'to discuss something in order to reach an agreement');
INSERT INTO word_form (form, lemma, language, form_type) VALUES ('negotiated', 'negotiate', 'en', 'past') ON CONFLICT (form, lemma, language) DO NOTHING;
INSERT INTO word_form (form, lemma, language, form_type) VALUES ('negotiating', 'negotiate', 'en', 'present participle') ON CONFLICT (form, lemma, language) DO NOTHING;
INSERT INTO word_form (form, lemma, language, form_type) VALUES ('negotiation', 'negotiate', 'en', 'derived noun') ON CONFLICT (form, lemma, language) DO NOTHING;
INSERT INTO dictionary_entry (source_id, headword, lemma, language, phonetic_uk, phonetic_us, frequency_rank)
SELECT id, 'opportunity', 'opportunity', 'en', 'ˌɒpəˈtjuːnəti', 'ˌɒpəˈtjuːnəti', 25 FROM dictionary_source WHERE code = 'seed-demo'
ON CONFLICT (source_id, headword, language) DO NOTHING;
INSERT INTO dictionary_sense (entry_id, part_of_speech, definition_en, definition_zh, example_en, synonyms, antonyms, collocations, sense_order)
SELECT e.id, 'noun', 'a chance to do something', '机会', 'This is a great opportunity to learn.', '{"chance"}', '{}', '{"take an opportunity"}', 0
FROM dictionary_entry e JOIN dictionary_source src ON src.id = e.source_id
WHERE src.code = 'seed-demo' AND e.headword = 'opportunity'
  AND NOT EXISTS (SELECT 1 FROM dictionary_sense s2 WHERE s2.entry_id = e.id AND s2.part_of_speech = 'noun' AND s2.definition_en = 'a chance to do something');
INSERT INTO word_form (form, lemma, language, form_type) VALUES ('opportunities', 'opportunity', 'en', 'plural') ON CONFLICT (form, lemma, language) DO NOTHING;
INSERT INTO dictionary_entry (source_id, headword, lemma, language, phonetic_uk, phonetic_us, frequency_rank)
SELECT id, 'perspective', 'perspective', 'en', 'pəˈspektɪv', 'pəˈspektɪv', 26 FROM dictionary_source WHERE code = 'seed-demo'
ON CONFLICT (source_id, headword, language) DO NOTHING;
INSERT INTO dictionary_sense (entry_id, part_of_speech, definition_en, definition_zh, example_en, synonyms, antonyms, collocations, sense_order)
SELECT e.id, 'noun', 'a particular way of viewing or understanding something', '视角；观点', 'Try to see it from her perspective.', '{"viewpoint"}', '{}', '{"from my perspective"}', 0
FROM dictionary_entry e JOIN dictionary_source src ON src.id = e.source_id
WHERE src.code = 'seed-demo' AND e.headword = 'perspective'
  AND NOT EXISTS (SELECT 1 FROM dictionary_sense s2 WHERE s2.entry_id = e.id AND s2.part_of_speech = 'noun' AND s2.definition_en = 'a particular way of viewing or understanding something');
INSERT INTO word_form (form, lemma, language, form_type) VALUES ('perspectives', 'perspective', 'en', 'plural') ON CONFLICT (form, lemma, language) DO NOTHING;
INSERT INTO dictionary_entry (source_id, headword, lemma, language, phonetic_uk, phonetic_us, frequency_rank)
SELECT id, 'quality', 'quality', 'en', 'ˈkwɒləti', 'ˈkwɒləti', 27 FROM dictionary_source WHERE code = 'seed-demo'
ON CONFLICT (source_id, headword, language) DO NOTHING;
INSERT INTO dictionary_sense (entry_id, part_of_speech, definition_en, definition_zh, example_en, synonyms, antonyms, collocations, sense_order)
SELECT e.id, 'noun', 'how good or bad something is; a characteristic', '质量；品质', 'Quality matters more than quantity.', '{}', '{}', '{"high quality"}', 0
FROM dictionary_entry e JOIN dictionary_source src ON src.id = e.source_id
WHERE src.code = 'seed-demo' AND e.headword = 'quality'
  AND NOT EXISTS (SELECT 1 FROM dictionary_sense s2 WHERE s2.entry_id = e.id AND s2.part_of_speech = 'noun' AND s2.definition_en = 'how good or bad something is; a characteristic');
INSERT INTO word_form (form, lemma, language, form_type) VALUES ('qualities', 'quality', 'en', 'plural') ON CONFLICT (form, lemma, language) DO NOTHING;
INSERT INTO dictionary_entry (source_id, headword, lemma, language, phonetic_uk, phonetic_us, frequency_rank)
SELECT id, 'reliable', 'reliable', 'en', 'rɪˈlaɪəbl', 'rɪˈlaɪəbl', 28 FROM dictionary_source WHERE code = 'seed-demo'
ON CONFLICT (source_id, headword, language) DO NOTHING;
INSERT INTO dictionary_sense (entry_id, part_of_speech, definition_en, definition_zh, example_en, synonyms, antonyms, collocations, sense_order)
SELECT e.id, 'adjective', 'able to be trusted to do what is expected', '可靠的', 'He is a reliable friend.', '{"dependable"}', '{"unreliable"}', '{"reliable source"}', 0
FROM dictionary_entry e JOIN dictionary_source src ON src.id = e.source_id
WHERE src.code = 'seed-demo' AND e.headword = 'reliable'
  AND NOT EXISTS (SELECT 1 FROM dictionary_sense s2 WHERE s2.entry_id = e.id AND s2.part_of_speech = 'adjective' AND s2.definition_en = 'able to be trusted to do what is expected');
INSERT INTO word_form (form, lemma, language, form_type) VALUES ('reliability', 'reliable', 'en', 'derived noun') ON CONFLICT (form, lemma, language) DO NOTHING;
INSERT INTO dictionary_entry (source_id, headword, lemma, language, phonetic_uk, phonetic_us, frequency_rank)
SELECT id, 'significant', 'significant', 'en', 'sɪɡˈnɪfɪkənt', 'sɪɡˈnɪfɪkənt', 29 FROM dictionary_source WHERE code = 'seed-demo'
ON CONFLICT (source_id, headword, language) DO NOTHING;
INSERT INTO dictionary_sense (entry_id, part_of_speech, definition_en, definition_zh, example_en, synonyms, antonyms, collocations, sense_order)
SELECT e.id, 'adjective', 'important or large enough to notice', '重要的；显著的', 'There was a significant improvement.', '{"important","notable"}', '{"minor"}', '{"significant change"}', 0
FROM dictionary_entry e JOIN dictionary_source src ON src.id = e.source_id
WHERE src.code = 'seed-demo' AND e.headword = 'significant'
  AND NOT EXISTS (SELECT 1 FROM dictionary_sense s2 WHERE s2.entry_id = e.id AND s2.part_of_speech = 'adjective' AND s2.definition_en = 'important or large enough to notice');
INSERT INTO word_form (form, lemma, language, form_type) VALUES ('significantly', 'significant', 'en', 'adverb') ON CONFLICT (form, lemma, language) DO NOTHING;
INSERT INTO dictionary_entry (source_id, headword, lemma, language, phonetic_uk, phonetic_us, frequency_rank)
SELECT id, 'transparent', 'transparent', 'en', 'trænsˈpærənt', 'trænsˈpærənt', 30 FROM dictionary_source WHERE code = 'seed-demo'
ON CONFLICT (source_id, headword, language) DO NOTHING;
INSERT INTO dictionary_sense (entry_id, part_of_speech, definition_en, definition_zh, example_en, synonyms, antonyms, collocations, sense_order)
SELECT e.id, 'adjective', 'easy to see through; open and honest', '透明的；公开的', 'The process should be transparent.', '{"clear","open"}', '{"opaque"}', '{"transparent process"}', 0
FROM dictionary_entry e JOIN dictionary_source src ON src.id = e.source_id
WHERE src.code = 'seed-demo' AND e.headword = 'transparent'
  AND NOT EXISTS (SELECT 1 FROM dictionary_sense s2 WHERE s2.entry_id = e.id AND s2.part_of_speech = 'adjective' AND s2.definition_en = 'easy to see through; open and honest');
INSERT INTO word_form (form, lemma, language, form_type) VALUES ('transparency', 'transparent', 'en', 'derived noun') ON CONFLICT (form, lemma, language) DO NOTHING;
INSERT INTO dictionary_entry (source_id, headword, lemma, language, phonetic_uk, phonetic_us, frequency_rank)
SELECT id, 'unique', 'unique', 'en', 'juˈniːk', 'juˈniːk', 31 FROM dictionary_source WHERE code = 'seed-demo'
ON CONFLICT (source_id, headword, language) DO NOTHING;
INSERT INTO dictionary_sense (entry_id, part_of_speech, definition_en, definition_zh, example_en, synonyms, antonyms, collocations, sense_order)
SELECT e.id, 'adjective', 'being the only one of its kind', '独特的；唯一的', 'Every fingerprint is unique.', '{"distinctive"}', '{"common"}', '{"unique opportunity"}', 0
FROM dictionary_entry e JOIN dictionary_source src ON src.id = e.source_id
WHERE src.code = 'seed-demo' AND e.headword = 'unique'
  AND NOT EXISTS (SELECT 1 FROM dictionary_sense s2 WHERE s2.entry_id = e.id AND s2.part_of_speech = 'adjective' AND s2.definition_en = 'being the only one of its kind');
INSERT INTO dictionary_entry (source_id, headword, lemma, language, phonetic_uk, phonetic_us, frequency_rank)
SELECT id, 'valuable', 'valuable', 'en', 'ˈvæljuəbl', 'ˈvæljuəbl', 32 FROM dictionary_source WHERE code = 'seed-demo'
ON CONFLICT (source_id, headword, language) DO NOTHING;
INSERT INTO dictionary_sense (entry_id, part_of_speech, definition_en, definition_zh, example_en, synonyms, antonyms, collocations, sense_order)
SELECT e.id, 'adjective', 'worth a lot of money or very useful', '宝贵的；有价值的', 'Thank you for your valuable advice.', '{"precious"}', '{"worthless"}', '{"valuable experience"}', 0
FROM dictionary_entry e JOIN dictionary_source src ON src.id = e.source_id
WHERE src.code = 'seed-demo' AND e.headword = 'valuable'
  AND NOT EXISTS (SELECT 1 FROM dictionary_sense s2 WHERE s2.entry_id = e.id AND s2.part_of_speech = 'adjective' AND s2.definition_en = 'worth a lot of money or very useful');
INSERT INTO dictionary_entry (source_id, headword, lemma, language, phonetic_uk, phonetic_us, frequency_rank)
SELECT id, 'wisdom', 'wisdom', 'en', 'ˈwɪzdəm', 'ˈwɪzdəm', 33 FROM dictionary_source WHERE code = 'seed-demo'
ON CONFLICT (source_id, headword, language) DO NOTHING;
INSERT INTO dictionary_sense (entry_id, part_of_speech, definition_en, definition_zh, example_en, synonyms, antonyms, collocations, sense_order)
SELECT e.id, 'noun', 'the ability to make good judgments based on knowledge and experience', '智慧', 'Wisdom comes with experience.', '{"insight"}', '{}', '{"words of wisdom"}', 0
FROM dictionary_entry e JOIN dictionary_source src ON src.id = e.source_id
WHERE src.code = 'seed-demo' AND e.headword = 'wisdom'
  AND NOT EXISTS (SELECT 1 FROM dictionary_sense s2 WHERE s2.entry_id = e.id AND s2.part_of_speech = 'noun' AND s2.definition_en = 'the ability to make good judgments based on knowledge and experience');
INSERT INTO dictionary_entry (source_id, headword, lemma, language, phonetic_uk, phonetic_us, frequency_rank)
SELECT id, 'abundant', 'abundant', 'en', 'əˈbʌndənt', 'əˈbʌndənt', 34 FROM dictionary_source WHERE code = 'seed-demo'
ON CONFLICT (source_id, headword, language) DO NOTHING;
INSERT INTO dictionary_sense (entry_id, part_of_speech, definition_en, definition_zh, example_en, synonyms, antonyms, collocations, sense_order)
SELECT e.id, 'adjective', 'existing in large quantities', '丰富的；充裕的', 'The region has abundant rainfall.', '{"plentiful"}', '{"scarce"}', '{"abundant resources"}', 0
FROM dictionary_entry e JOIN dictionary_source src ON src.id = e.source_id
WHERE src.code = 'seed-demo' AND e.headword = 'abundant'
  AND NOT EXISTS (SELECT 1 FROM dictionary_sense s2 WHERE s2.entry_id = e.id AND s2.part_of_speech = 'adjective' AND s2.definition_en = 'existing in large quantities');
INSERT INTO word_form (form, lemma, language, form_type) VALUES ('abundance', 'abundant', 'en', 'derived noun') ON CONFLICT (form, lemma, language) DO NOTHING;
INSERT INTO dictionary_entry (source_id, headword, lemma, language, phonetic_uk, phonetic_us, frequency_rank)
SELECT id, 'brave', 'brave', 'en', 'breɪv', 'breɪv', 35 FROM dictionary_source WHERE code = 'seed-demo'
ON CONFLICT (source_id, headword, language) DO NOTHING;
INSERT INTO dictionary_sense (entry_id, part_of_speech, definition_en, definition_zh, example_en, synonyms, antonyms, collocations, sense_order)
SELECT e.id, 'adjective', 'ready to face danger or pain without fear', '勇敢的', 'Be brave and speak up.', '{"courageous"}', '{"cowardly"}', '{"brave decision"}', 0
FROM dictionary_entry e JOIN dictionary_source src ON src.id = e.source_id
WHERE src.code = 'seed-demo' AND e.headword = 'brave'
  AND NOT EXISTS (SELECT 1 FROM dictionary_sense s2 WHERE s2.entry_id = e.id AND s2.part_of_speech = 'adjective' AND s2.definition_en = 'ready to face danger or pain without fear');
INSERT INTO word_form (form, lemma, language, form_type) VALUES ('bravery', 'brave', 'en', 'derived noun') ON CONFLICT (form, lemma, language) DO NOTHING;
INSERT INTO dictionary_entry (source_id, headword, lemma, language, phonetic_uk, phonetic_us, frequency_rank)
SELECT id, 'curious', 'curious', 'en', 'ˈkjʊəriəs', 'ˈkjʊəriəs', 36 FROM dictionary_source WHERE code = 'seed-demo'
ON CONFLICT (source_id, headword, language) DO NOTHING;
INSERT INTO dictionary_sense (entry_id, part_of_speech, definition_en, definition_zh, example_en, synonyms, antonyms, collocations, sense_order)
SELECT e.id, 'adjective', 'wanting to know or learn new things', '好奇的', 'Curious minds ask questions.', '{"inquisitive"}', '{}', '{"curious about"}', 0
FROM dictionary_entry e JOIN dictionary_source src ON src.id = e.source_id
WHERE src.code = 'seed-demo' AND e.headword = 'curious'
  AND NOT EXISTS (SELECT 1 FROM dictionary_sense s2 WHERE s2.entry_id = e.id AND s2.part_of_speech = 'adjective' AND s2.definition_en = 'wanting to know or learn new things');
INSERT INTO word_form (form, lemma, language, form_type) VALUES ('curiosity', 'curious', 'en', 'derived noun') ON CONFLICT (form, lemma, language) DO NOTHING;
INSERT INTO dictionary_entry (source_id, headword, lemma, language, phonetic_uk, phonetic_us, frequency_rank)
SELECT id, 'deliberate', 'deliberate', 'en', 'dɪˈlɪbərət', 'dɪˈlɪbərət', 37 FROM dictionary_source WHERE code = 'seed-demo'
ON CONFLICT (source_id, headword, language) DO NOTHING;
INSERT INTO dictionary_sense (entry_id, part_of_speech, definition_en, definition_zh, example_en, synonyms, antonyms, collocations, sense_order)
SELECT e.id, 'adjective', 'done on purpose; careful and unhurried', '故意的；深思熟虑的', 'It was a deliberate choice.', '{"intentional"}', '{"accidental"}', '{"deliberate effort"}', 0
FROM dictionary_entry e JOIN dictionary_source src ON src.id = e.source_id
WHERE src.code = 'seed-demo' AND e.headword = 'deliberate'
  AND NOT EXISTS (SELECT 1 FROM dictionary_sense s2 WHERE s2.entry_id = e.id AND s2.part_of_speech = 'adjective' AND s2.definition_en = 'done on purpose; careful and unhurried');
INSERT INTO word_form (form, lemma, language, form_type) VALUES ('deliberately', 'deliberate', 'en', 'adverb') ON CONFLICT (form, lemma, language) DO NOTHING;
INSERT INTO dictionary_entry (source_id, headword, lemma, language, phonetic_uk, phonetic_us, frequency_rank)
SELECT id, 'efficient', 'efficient', 'en', 'ɪˈfɪʃnt', 'ɪˈfɪʃnt', 38 FROM dictionary_source WHERE code = 'seed-demo'
ON CONFLICT (source_id, headword, language) DO NOTHING;
INSERT INTO dictionary_sense (entry_id, part_of_speech, definition_en, definition_zh, example_en, synonyms, antonyms, collocations, sense_order)
SELECT e.id, 'adjective', 'working well without wasting time or energy', '高效的', 'An efficient system saves time.', '{"effective"}', '{"inefficient"}', '{"efficient process"}', 0
FROM dictionary_entry e JOIN dictionary_source src ON src.id = e.source_id
WHERE src.code = 'seed-demo' AND e.headword = 'efficient'
  AND NOT EXISTS (SELECT 1 FROM dictionary_sense s2 WHERE s2.entry_id = e.id AND s2.part_of_speech = 'adjective' AND s2.definition_en = 'working well without wasting time or energy');
INSERT INTO word_form (form, lemma, language, form_type) VALUES ('efficiency', 'efficient', 'en', 'derived noun') ON CONFLICT (form, lemma, language) DO NOTHING;
INSERT INTO dictionary_entry (source_id, headword, lemma, language, phonetic_uk, phonetic_us, frequency_rank)
SELECT id, 'frequent', 'frequent', 'en', 'ˈfriːkwənt', 'ˈfriːkwənt', 39 FROM dictionary_source WHERE code = 'seed-demo'
ON CONFLICT (source_id, headword, language) DO NOTHING;
INSERT INTO dictionary_sense (entry_id, part_of_speech, definition_en, definition_zh, example_en, synonyms, antonyms, collocations, sense_order)
SELECT e.id, 'adjective', 'happening often', '频繁的', 'Frequent practice improves skill.', '{"regular"}', '{"rare"}', '{"frequent visitor"}', 0
FROM dictionary_entry e JOIN dictionary_source src ON src.id = e.source_id
WHERE src.code = 'seed-demo' AND e.headword = 'frequent'
  AND NOT EXISTS (SELECT 1 FROM dictionary_sense s2 WHERE s2.entry_id = e.id AND s2.part_of_speech = 'adjective' AND s2.definition_en = 'happening often');
INSERT INTO word_form (form, lemma, language, form_type) VALUES ('frequently', 'frequent', 'en', 'adverb') ON CONFLICT (form, lemma, language) DO NOTHING;
INSERT INTO word_form (form, lemma, language, form_type) VALUES ('frequency', 'frequent', 'en', 'derived noun') ON CONFLICT (form, lemma, language) DO NOTHING;
INSERT INTO dictionary_entry (source_id, headword, lemma, language, phonetic_uk, phonetic_us, frequency_rank)
SELECT id, 'generous', 'generous', 'en', 'ˈdʒenərəs', 'ˈdʒenərəs', 40 FROM dictionary_source WHERE code = 'seed-demo'
ON CONFLICT (source_id, headword, language) DO NOTHING;
INSERT INTO dictionary_sense (entry_id, part_of_speech, definition_en, definition_zh, example_en, synonyms, antonyms, collocations, sense_order)
SELECT e.id, 'adjective', 'willing to give or share freely', '慷慨的', 'She is generous with her time.', '{"giving"}', '{"stingy"}', '{"generous offer"}', 0
FROM dictionary_entry e JOIN dictionary_source src ON src.id = e.source_id
WHERE src.code = 'seed-demo' AND e.headword = 'generous'
  AND NOT EXISTS (SELECT 1 FROM dictionary_sense s2 WHERE s2.entry_id = e.id AND s2.part_of_speech = 'adjective' AND s2.definition_en = 'willing to give or share freely');
INSERT INTO word_form (form, lemma, language, form_type) VALUES ('generosity', 'generous', 'en', 'derived noun') ON CONFLICT (form, lemma, language) DO NOTHING;
INSERT INTO dictionary_entry (source_id, headword, lemma, language, phonetic_uk, phonetic_us, frequency_rank)
SELECT id, 'honest', 'honest', 'en', 'ˈɒnɪst', 'ˈɒnɪst', 41 FROM dictionary_source WHERE code = 'seed-demo'
ON CONFLICT (source_id, headword, language) DO NOTHING;
INSERT INTO dictionary_sense (entry_id, part_of_speech, definition_en, definition_zh, example_en, synonyms, antonyms, collocations, sense_order)
SELECT e.id, 'adjective', 'truthful and sincere', '诚实的', 'Be honest with yourself.', '{"truthful"}', '{"dishonest"}', '{"honest answer"}', 0
FROM dictionary_entry e JOIN dictionary_source src ON src.id = e.source_id
WHERE src.code = 'seed-demo' AND e.headword = 'honest'
  AND NOT EXISTS (SELECT 1 FROM dictionary_sense s2 WHERE s2.entry_id = e.id AND s2.part_of_speech = 'adjective' AND s2.definition_en = 'truthful and sincere');
INSERT INTO word_form (form, lemma, language, form_type) VALUES ('honesty', 'honest', 'en', 'derived noun') ON CONFLICT (form, lemma, language) DO NOTHING;
INSERT INTO dictionary_entry (source_id, headword, lemma, language, phonetic_uk, phonetic_us, frequency_rank)
SELECT id, 'improve', 'improve', 'en', 'ɪmˈpruːv', 'ɪmˈpruːv', 42 FROM dictionary_source WHERE code = 'seed-demo'
ON CONFLICT (source_id, headword, language) DO NOTHING;
INSERT INTO dictionary_sense (entry_id, part_of_speech, definition_en, definition_zh, example_en, synonyms, antonyms, collocations, sense_order)
SELECT e.id, 'verb', 'to become or make something better', '改善；提高', 'Practice improves performance.', '{"enhance"}', '{"worsen"}', '{"improve skills"}', 0
FROM dictionary_entry e JOIN dictionary_source src ON src.id = e.source_id
WHERE src.code = 'seed-demo' AND e.headword = 'improve'
  AND NOT EXISTS (SELECT 1 FROM dictionary_sense s2 WHERE s2.entry_id = e.id AND s2.part_of_speech = 'verb' AND s2.definition_en = 'to become or make something better');
INSERT INTO word_form (form, lemma, language, form_type) VALUES ('improved', 'improve', 'en', 'past') ON CONFLICT (form, lemma, language) DO NOTHING;
INSERT INTO word_form (form, lemma, language, form_type) VALUES ('improving', 'improve', 'en', 'present participle') ON CONFLICT (form, lemma, language) DO NOTHING;
INSERT INTO word_form (form, lemma, language, form_type) VALUES ('improvement', 'improve', 'en', 'derived noun') ON CONFLICT (form, lemma, language) DO NOTHING;
INSERT INTO dictionary_entry (source_id, headword, lemma, language, phonetic_uk, phonetic_us, frequency_rank)
SELECT id, 'learn', 'learn', 'en', 'lɜːn', 'lɜːn', 43 FROM dictionary_source WHERE code = 'seed-demo'
ON CONFLICT (source_id, headword, language) DO NOTHING;
INSERT INTO dictionary_sense (entry_id, part_of_speech, definition_en, definition_zh, example_en, synonyms, antonyms, collocations, sense_order)
SELECT e.id, 'verb', 'to gain knowledge or skill through study or experience', '学习；学会', 'We learn from mistakes.', '{"study"}', '{}', '{"learn from"}', 0
FROM dictionary_entry e JOIN dictionary_source src ON src.id = e.source_id
WHERE src.code = 'seed-demo' AND e.headword = 'learn'
  AND NOT EXISTS (SELECT 1 FROM dictionary_sense s2 WHERE s2.entry_id = e.id AND s2.part_of_speech = 'verb' AND s2.definition_en = 'to gain knowledge or skill through study or experience');
INSERT INTO word_form (form, lemma, language, form_type) VALUES ('learned', 'learn', 'en', 'past') ON CONFLICT (form, lemma, language) DO NOTHING;
INSERT INTO word_form (form, lemma, language, form_type) VALUES ('learning', 'learn', 'en', 'present participle') ON CONFLICT (form, lemma, language) DO NOTHING;
INSERT INTO word_form (form, lemma, language, form_type) VALUES ('learner', 'learn', 'en', 'derived noun') ON CONFLICT (form, lemma, language) DO NOTHING;
INSERT INTO dictionary_entry (source_id, headword, lemma, language, phonetic_uk, phonetic_us, frequency_rank)
SELECT id, 'modern', 'modern', 'en', 'ˈmɒdn', 'ˈmɒdn', 44 FROM dictionary_source WHERE code = 'seed-demo'
ON CONFLICT (source_id, headword, language) DO NOTHING;
INSERT INTO dictionary_sense (entry_id, part_of_speech, definition_en, definition_zh, example_en, synonyms, antonyms, collocations, sense_order)
SELECT e.id, 'adjective', 'relating to the present time; new in style', '现代的', 'Modern technology changes fast.', '{"contemporary"}', '{"ancient"}', '{"modern society"}', 0
FROM dictionary_entry e JOIN dictionary_source src ON src.id = e.source_id
WHERE src.code = 'seed-demo' AND e.headword = 'modern'
  AND NOT EXISTS (SELECT 1 FROM dictionary_sense s2 WHERE s2.entry_id = e.id AND s2.part_of_speech = 'adjective' AND s2.definition_en = 'relating to the present time; new in style');
INSERT INTO dictionary_entry (source_id, headword, lemma, language, phonetic_uk, phonetic_us, frequency_rank)
SELECT id, 'natural', 'natural', 'en', 'ˈnætʃrəl', 'ˈnætʃrəl', 45 FROM dictionary_source WHERE code = 'seed-demo'
ON CONFLICT (source_id, headword, language) DO NOTHING;
INSERT INTO dictionary_sense (entry_id, part_of_speech, definition_en, definition_zh, example_en, synonyms, antonyms, collocations, sense_order)
SELECT e.id, 'adjective', 'existing in nature; normal and expected', '自然的；天然的', 'It is natural to feel nervous.', '{}', '{"artificial"}', '{"natural resources"}', 0
FROM dictionary_entry e JOIN dictionary_source src ON src.id = e.source_id
WHERE src.code = 'seed-demo' AND e.headword = 'natural'
  AND NOT EXISTS (SELECT 1 FROM dictionary_sense s2 WHERE s2.entry_id = e.id AND s2.part_of_speech = 'adjective' AND s2.definition_en = 'existing in nature; normal and expected');
INSERT INTO word_form (form, lemma, language, form_type) VALUES ('naturally', 'natural', 'en', 'adverb') ON CONFLICT (form, lemma, language) DO NOTHING;
INSERT INTO word_form (form, lemma, language, form_type) VALUES ('nature', 'natural', 'en', 'derived noun') ON CONFLICT (form, lemma, language) DO NOTHING;
INSERT INTO dictionary_entry (source_id, headword, lemma, language, phonetic_uk, phonetic_us, frequency_rank)
SELECT id, 'observe', 'observe', 'en', 'əbˈzɜːv', 'əbˈzɜːv', 46 FROM dictionary_source WHERE code = 'seed-demo'
ON CONFLICT (source_id, headword, language) DO NOTHING;
INSERT INTO dictionary_sense (entry_id, part_of_speech, definition_en, definition_zh, example_en, synonyms, antonyms, collocations, sense_order)
SELECT e.id, 'verb', 'to watch carefully; to notice', '观察；注意到', 'Observe how the system behaves.', '{"watch","notice"}', '{}', '{"observe carefully"}', 0
FROM dictionary_entry e JOIN dictionary_source src ON src.id = e.source_id
WHERE src.code = 'seed-demo' AND e.headword = 'observe'
  AND NOT EXISTS (SELECT 1 FROM dictionary_sense s2 WHERE s2.entry_id = e.id AND s2.part_of_speech = 'verb' AND s2.definition_en = 'to watch carefully; to notice');
INSERT INTO word_form (form, lemma, language, form_type) VALUES ('observed', 'observe', 'en', 'past') ON CONFLICT (form, lemma, language) DO NOTHING;
INSERT INTO word_form (form, lemma, language, form_type) VALUES ('observing', 'observe', 'en', 'present participle') ON CONFLICT (form, lemma, language) DO NOTHING;
INSERT INTO word_form (form, lemma, language, form_type) VALUES ('observation', 'observe', 'en', 'derived noun') ON CONFLICT (form, lemma, language) DO NOTHING;
INSERT INTO dictionary_entry (source_id, headword, lemma, language, phonetic_uk, phonetic_us, frequency_rank)
SELECT id, 'patient', 'patient', 'en', 'ˈpeɪʃnt', 'ˈpeɪʃnt', 47 FROM dictionary_source WHERE code = 'seed-demo'
ON CONFLICT (source_id, headword, language) DO NOTHING;
INSERT INTO dictionary_sense (entry_id, part_of_speech, definition_en, definition_zh, example_en, synonyms, antonyms, collocations, sense_order)
SELECT e.id, 'adjective', 'able to wait calmly without becoming annoyed', '有耐心的', 'Be patient with beginners.', '{"calm"}', '{"impatient"}', '{"patient teacher"}', 0
FROM dictionary_entry e JOIN dictionary_source src ON src.id = e.source_id
WHERE src.code = 'seed-demo' AND e.headword = 'patient'
  AND NOT EXISTS (SELECT 1 FROM dictionary_sense s2 WHERE s2.entry_id = e.id AND s2.part_of_speech = 'adjective' AND s2.definition_en = 'able to wait calmly without becoming annoyed');
INSERT INTO word_form (form, lemma, language, form_type) VALUES ('patience', 'patient', 'en', 'derived noun') ON CONFLICT (form, lemma, language) DO NOTHING;
INSERT INTO word_form (form, lemma, language, form_type) VALUES ('patiently', 'patient', 'en', 'adverb') ON CONFLICT (form, lemma, language) DO NOTHING;
INSERT INTO dictionary_entry (source_id, headword, lemma, language, phonetic_uk, phonetic_us, frequency_rank)
SELECT id, 'quiet', 'quiet', 'en', 'ˈkwaɪət', 'ˈkwaɪət', 48 FROM dictionary_source WHERE code = 'seed-demo'
ON CONFLICT (source_id, headword, language) DO NOTHING;
INSERT INTO dictionary_sense (entry_id, part_of_speech, definition_en, definition_zh, example_en, synonyms, antonyms, collocations, sense_order)
SELECT e.id, 'adjective', 'making little or no noise', '安静的', 'The library is quiet.', '{"silent"}', '{"loud"}', '{"quiet place"}', 0
FROM dictionary_entry e JOIN dictionary_source src ON src.id = e.source_id
WHERE src.code = 'seed-demo' AND e.headword = 'quiet'
  AND NOT EXISTS (SELECT 1 FROM dictionary_sense s2 WHERE s2.entry_id = e.id AND s2.part_of_speech = 'adjective' AND s2.definition_en = 'making little or no noise');
INSERT INTO word_form (form, lemma, language, form_type) VALUES ('quietly', 'quiet', 'en', 'adverb') ON CONFLICT (form, lemma, language) DO NOTHING;
INSERT INTO dictionary_entry (source_id, headword, lemma, language, phonetic_uk, phonetic_us, frequency_rank)
SELECT id, 'rapid', 'rapid', 'en', 'ˈræpɪd', 'ˈræpɪd', 49 FROM dictionary_source WHERE code = 'seed-demo'
ON CONFLICT (source_id, headword, language) DO NOTHING;
INSERT INTO dictionary_sense (entry_id, part_of_speech, definition_en, definition_zh, example_en, synonyms, antonyms, collocations, sense_order)
SELECT e.id, 'adjective', 'happening quickly', '迅速的', 'The city saw rapid growth.', '{"fast","swift"}', '{"slow"}', '{"rapid growth"}', 0
FROM dictionary_entry e JOIN dictionary_source src ON src.id = e.source_id
WHERE src.code = 'seed-demo' AND e.headword = 'rapid'
  AND NOT EXISTS (SELECT 1 FROM dictionary_sense s2 WHERE s2.entry_id = e.id AND s2.part_of_speech = 'adjective' AND s2.definition_en = 'happening quickly');
INSERT INTO word_form (form, lemma, language, form_type) VALUES ('rapidly', 'rapid', 'en', 'adverb') ON CONFLICT (form, lemma, language) DO NOTHING;
INSERT INTO dictionary_entry (source_id, headword, lemma, language, phonetic_uk, phonetic_us, frequency_rank)
SELECT id, 'simple', 'simple', 'en', 'ˈsɪmpl', 'ˈsɪmpl', 50 FROM dictionary_source WHERE code = 'seed-demo'
ON CONFLICT (source_id, headword, language) DO NOTHING;
INSERT INTO dictionary_sense (entry_id, part_of_speech, definition_en, definition_zh, example_en, synonyms, antonyms, collocations, sense_order)
SELECT e.id, 'adjective', 'easy to understand or do; not complicated', '简单的', 'Keep the design simple.', '{"easy"}', '{"complex"}', '{"simple solution"}', 0
FROM dictionary_entry e JOIN dictionary_source src ON src.id = e.source_id
WHERE src.code = 'seed-demo' AND e.headword = 'simple'
  AND NOT EXISTS (SELECT 1 FROM dictionary_sense s2 WHERE s2.entry_id = e.id AND s2.part_of_speech = 'adjective' AND s2.definition_en = 'easy to understand or do; not complicated');
INSERT INTO word_form (form, lemma, language, form_type) VALUES ('simply', 'simple', 'en', 'adverb') ON CONFLICT (form, lemma, language) DO NOTHING;
INSERT INTO word_form (form, lemma, language, form_type) VALUES ('simplicity', 'simple', 'en', 'derived noun') ON CONFLICT (form, lemma, language) DO NOTHING;
INSERT INTO dictionary_entry (source_id, headword, lemma, language, phonetic_uk, phonetic_us, frequency_rank)
SELECT id, 'traditional', 'traditional', 'en', 'trəˈdɪʃənl', 'trəˈdɪʃənl', 51 FROM dictionary_source WHERE code = 'seed-demo'
ON CONFLICT (source_id, headword, language) DO NOTHING;
INSERT INTO dictionary_sense (entry_id, part_of_speech, definition_en, definition_zh, example_en, synonyms, antonyms, collocations, sense_order)
SELECT e.id, 'adjective', 'following customs that have existed for a long time', '传统的', 'They wore traditional clothes.', '{"conventional"}', '{"modern"}', '{"traditional culture"}', 0
FROM dictionary_entry e JOIN dictionary_source src ON src.id = e.source_id
WHERE src.code = 'seed-demo' AND e.headword = 'traditional'
  AND NOT EXISTS (SELECT 1 FROM dictionary_sense s2 WHERE s2.entry_id = e.id AND s2.part_of_speech = 'adjective' AND s2.definition_en = 'following customs that have existed for a long time');
INSERT INTO word_form (form, lemma, language, form_type) VALUES ('tradition', 'traditional', 'en', 'derived noun') ON CONFLICT (form, lemma, language) DO NOTHING;
INSERT INTO word_form (form, lemma, language, form_type) VALUES ('traditionally', 'traditional', 'en', 'adverb') ON CONFLICT (form, lemma, language) DO NOTHING;
INSERT INTO dictionary_entry (source_id, headword, lemma, language, phonetic_uk, phonetic_us, frequency_rank)
SELECT id, 'understand', 'understand', 'en', 'ˌʌndəˈstænd', 'ˌʌndəˈstænd', 52 FROM dictionary_source WHERE code = 'seed-demo'
ON CONFLICT (source_id, headword, language) DO NOTHING;
INSERT INTO dictionary_sense (entry_id, part_of_speech, definition_en, definition_zh, example_en, synonyms, antonyms, collocations, sense_order)
SELECT e.id, 'verb', 'to know the meaning of something', '理解；懂', 'I understand your concern.', '{"comprehend"}', '{"misunderstand"}', '{"understand clearly"}', 0
FROM dictionary_entry e JOIN dictionary_source src ON src.id = e.source_id
WHERE src.code = 'seed-demo' AND e.headword = 'understand'
  AND NOT EXISTS (SELECT 1 FROM dictionary_sense s2 WHERE s2.entry_id = e.id AND s2.part_of_speech = 'verb' AND s2.definition_en = 'to know the meaning of something');
INSERT INTO word_form (form, lemma, language, form_type) VALUES ('understood', 'understand', 'en', 'past') ON CONFLICT (form, lemma, language) DO NOTHING;
INSERT INTO word_form (form, lemma, language, form_type) VALUES ('understanding', 'understand', 'en', 'present participle') ON CONFLICT (form, lemma, language) DO NOTHING;
INSERT INTO dictionary_entry (source_id, headword, lemma, language, phonetic_uk, phonetic_us, frequency_rank)
SELECT id, 'various', 'various', 'en', 'ˈveəriəs', 'ˈveəriəs', 53 FROM dictionary_source WHERE code = 'seed-demo'
ON CONFLICT (source_id, headword, language) DO NOTHING;
INSERT INTO dictionary_sense (entry_id, part_of_speech, definition_en, definition_zh, example_en, synonyms, antonyms, collocations, sense_order)
SELECT e.id, 'adjective', 'of different kinds', '各种各样的', 'Various methods were tested.', '{"diverse"}', '{}', '{"various reasons"}', 0
FROM dictionary_entry e JOIN dictionary_source src ON src.id = e.source_id
WHERE src.code = 'seed-demo' AND e.headword = 'various'
  AND NOT EXISTS (SELECT 1 FROM dictionary_sense s2 WHERE s2.entry_id = e.id AND s2.part_of_speech = 'adjective' AND s2.definition_en = 'of different kinds');
INSERT INTO word_form (form, lemma, language, form_type) VALUES ('variety', 'various', 'en', 'derived noun') ON CONFLICT (form, lemma, language) DO NOTHING;
INSERT INTO dictionary_entry (source_id, headword, lemma, language, phonetic_uk, phonetic_us, frequency_rank)
SELECT id, 'wonder', 'wonder', 'en', 'ˈwʌndə', 'ˈwʌndə', 54 FROM dictionary_source WHERE code = 'seed-demo'
ON CONFLICT (source_id, headword, language) DO NOTHING;
INSERT INTO dictionary_sense (entry_id, part_of_speech, definition_en, definition_zh, example_en, synonyms, antonyms, collocations, sense_order)
SELECT e.id, 'verb', 'to think about something with curiosity; to be surprised', '想知道；惊叹', 'I wonder why it failed.', '{}', '{}', '{"wonder why"}', 0
FROM dictionary_entry e JOIN dictionary_source src ON src.id = e.source_id
WHERE src.code = 'seed-demo' AND e.headword = 'wonder'
  AND NOT EXISTS (SELECT 1 FROM dictionary_sense s2 WHERE s2.entry_id = e.id AND s2.part_of_speech = 'verb' AND s2.definition_en = 'to think about something with curiosity; to be surprised');
INSERT INTO word_form (form, lemma, language, form_type) VALUES ('wondered', 'wonder', 'en', 'past') ON CONFLICT (form, lemma, language) DO NOTHING;
INSERT INTO word_form (form, lemma, language, form_type) VALUES ('wonderful', 'wonder', 'en', 'derived adjective') ON CONFLICT (form, lemma, language) DO NOTHING;
INSERT INTO dictionary_entry (source_id, headword, lemma, language, phonetic_uk, phonetic_us, frequency_rank)
SELECT id, 'achieve', 'achieve', 'en', 'əˈtʃiːv', 'əˈtʃiːv', 55 FROM dictionary_source WHERE code = 'seed-demo'
ON CONFLICT (source_id, headword, language) DO NOTHING;
INSERT INTO dictionary_sense (entry_id, part_of_speech, definition_en, definition_zh, example_en, synonyms, antonyms, collocations, sense_order)
SELECT e.id, 'verb', 'to succeed in reaching a goal', '实现；取得', 'You can achieve your goals.', '{"accomplish"}', '{"fail"}', '{"achieve success"}', 0
FROM dictionary_entry e JOIN dictionary_source src ON src.id = e.source_id
WHERE src.code = 'seed-demo' AND e.headword = 'achieve'
  AND NOT EXISTS (SELECT 1 FROM dictionary_sense s2 WHERE s2.entry_id = e.id AND s2.part_of_speech = 'verb' AND s2.definition_en = 'to succeed in reaching a goal');
INSERT INTO word_form (form, lemma, language, form_type) VALUES ('achieved', 'achieve', 'en', 'past') ON CONFLICT (form, lemma, language) DO NOTHING;
INSERT INTO word_form (form, lemma, language, form_type) VALUES ('achieving', 'achieve', 'en', 'present participle') ON CONFLICT (form, lemma, language) DO NOTHING;
INSERT INTO word_form (form, lemma, language, form_type) VALUES ('achievement', 'achieve', 'en', 'derived noun') ON CONFLICT (form, lemma, language) DO NOTHING;
INSERT INTO dictionary_entry (source_id, headword, lemma, language, phonetic_uk, phonetic_us, frequency_rank)
SELECT id, 'benefit', 'benefit', 'en', 'ˈbenɪfɪt', 'ˈbenɪfɪt', 56 FROM dictionary_source WHERE code = 'seed-demo'
ON CONFLICT (source_id, headword, language) DO NOTHING;
INSERT INTO dictionary_sense (entry_id, part_of_speech, definition_en, definition_zh, example_en, synonyms, antonyms, collocations, sense_order)
SELECT e.id, 'noun', 'an advantage or helpful effect', '益处；好处', 'Reading has many benefits.', '{"advantage"}', '{"drawback"}', '{"health benefit"}', 0
FROM dictionary_entry e JOIN dictionary_source src ON src.id = e.source_id
WHERE src.code = 'seed-demo' AND e.headword = 'benefit'
  AND NOT EXISTS (SELECT 1 FROM dictionary_sense s2 WHERE s2.entry_id = e.id AND s2.part_of_speech = 'noun' AND s2.definition_en = 'an advantage or helpful effect');
INSERT INTO word_form (form, lemma, language, form_type) VALUES ('benefits', 'benefit', 'en', 'plural') ON CONFLICT (form, lemma, language) DO NOTHING;
INSERT INTO word_form (form, lemma, language, form_type) VALUES ('beneficial', 'benefit', 'en', 'derived adjective') ON CONFLICT (form, lemma, language) DO NOTHING;
INSERT INTO dictionary_entry (source_id, headword, lemma, language, phonetic_uk, phonetic_us, frequency_rank)
SELECT id, 'challenge', 'challenge', 'en', 'ˈtʃælɪndʒ', 'ˈtʃælɪndʒ', 57 FROM dictionary_source WHERE code = 'seed-demo'
ON CONFLICT (source_id, headword, language) DO NOTHING;
INSERT INTO dictionary_sense (entry_id, part_of_speech, definition_en, definition_zh, example_en, synonyms, antonyms, collocations, sense_order)
SELECT e.id, 'noun', 'a difficult task or problem', '挑战', 'This is a new challenge.', '{"difficulty"}', '{}', '{"face a challenge"}', 0
FROM dictionary_entry e JOIN dictionary_source src ON src.id = e.source_id
WHERE src.code = 'seed-demo' AND e.headword = 'challenge'
  AND NOT EXISTS (SELECT 1 FROM dictionary_sense s2 WHERE s2.entry_id = e.id AND s2.part_of_speech = 'noun' AND s2.definition_en = 'a difficult task or problem');
INSERT INTO word_form (form, lemma, language, form_type) VALUES ('challenges', 'challenge', 'en', 'plural') ON CONFLICT (form, lemma, language) DO NOTHING;
INSERT INTO word_form (form, lemma, language, form_type) VALUES ('challenging', 'challenge', 'en', 'derived adjective') ON CONFLICT (form, lemma, language) DO NOTHING;
INSERT INTO dictionary_entry (source_id, headword, lemma, language, phonetic_uk, phonetic_us, frequency_rank)
SELECT id, 'develop', 'develop', 'en', 'dɪˈveləp', 'dɪˈveləp', 58 FROM dictionary_source WHERE code = 'seed-demo'
ON CONFLICT (source_id, headword, language) DO NOTHING;
INSERT INTO dictionary_sense (entry_id, part_of_speech, definition_en, definition_zh, example_en, synonyms, antonyms, collocations, sense_order)
SELECT e.id, 'verb', 'to grow or change into a more advanced form; to create', '发展；开发', 'Develop good habits early.', '{"grow","create"}', '{}', '{"develop skills"}', 0
FROM dictionary_entry e JOIN dictionary_source src ON src.id = e.source_id
WHERE src.code = 'seed-demo' AND e.headword = 'develop'
  AND NOT EXISTS (SELECT 1 FROM dictionary_sense s2 WHERE s2.entry_id = e.id AND s2.part_of_speech = 'verb' AND s2.definition_en = 'to grow or change into a more advanced form; to create');
INSERT INTO word_form (form, lemma, language, form_type) VALUES ('developed', 'develop', 'en', 'past') ON CONFLICT (form, lemma, language) DO NOTHING;
INSERT INTO word_form (form, lemma, language, form_type) VALUES ('developing', 'develop', 'en', 'present participle') ON CONFLICT (form, lemma, language) DO NOTHING;
INSERT INTO word_form (form, lemma, language, form_type) VALUES ('development', 'develop', 'en', 'derived noun') ON CONFLICT (form, lemma, language) DO NOTHING;
INSERT INTO dictionary_entry (source_id, headword, lemma, language, phonetic_uk, phonetic_us, frequency_rank)
SELECT id, 'environment', 'environment', 'en', 'ɪnˈvaɪrənmənt', 'ɪnˈvaɪrənmənt', 59 FROM dictionary_source WHERE code = 'seed-demo'
ON CONFLICT (source_id, headword, language) DO NOTHING;
INSERT INTO dictionary_sense (entry_id, part_of_speech, definition_en, definition_zh, example_en, synonyms, antonyms, collocations, sense_order)
SELECT e.id, 'noun', 'the natural world around us; surrounding conditions', '环境', 'Protect the environment.', '{"surroundings"}', '{}', '{"working environment"}', 0
FROM dictionary_entry e JOIN dictionary_source src ON src.id = e.source_id
WHERE src.code = 'seed-demo' AND e.headword = 'environment'
  AND NOT EXISTS (SELECT 1 FROM dictionary_sense s2 WHERE s2.entry_id = e.id AND s2.part_of_speech = 'noun' AND s2.definition_en = 'the natural world around us; surrounding conditions');
INSERT INTO word_form (form, lemma, language, form_type) VALUES ('environmental', 'environment', 'en', 'derived adjective') ON CONFLICT (form, lemma, language) DO NOTHING;
INSERT INTO dictionary_entry (source_id, headword, lemma, language, phonetic_uk, phonetic_us, frequency_rank)
SELECT id, 'future', 'future', 'en', 'ˈfjuːtʃə', 'ˈfjuːtʃə', 60 FROM dictionary_source WHERE code = 'seed-demo'
ON CONFLICT (source_id, headword, language) DO NOTHING;
INSERT INTO dictionary_sense (entry_id, part_of_speech, definition_en, definition_zh, example_en, synonyms, antonyms, collocations, sense_order)
SELECT e.id, 'noun', 'the time that is yet to come', '未来', 'Plan for the future.', '{}', '{"past"}', '{"in the future"}', 0
FROM dictionary_entry e JOIN dictionary_source src ON src.id = e.source_id
WHERE src.code = 'seed-demo' AND e.headword = 'future'
  AND NOT EXISTS (SELECT 1 FROM dictionary_sense s2 WHERE s2.entry_id = e.id AND s2.part_of_speech = 'noun' AND s2.definition_en = 'the time that is yet to come');
INSERT INTO dictionary_entry (source_id, headword, lemma, language, phonetic_uk, phonetic_us, frequency_rank)
SELECT id, 'growth', 'growth', 'en', 'ɡrəʊθ', 'ɡrəʊθ', 61 FROM dictionary_source WHERE code = 'seed-demo'
ON CONFLICT (source_id, headword, language) DO NOTHING;
INSERT INTO dictionary_sense (entry_id, part_of_speech, definition_en, definition_zh, example_en, synonyms, antonyms, collocations, sense_order)
SELECT e.id, 'noun', 'the process of growing or increasing', '增长；成长', 'Economic growth slowed down.', '{"increase"}', '{"decline"}', '{"economic growth"}', 0
FROM dictionary_entry e JOIN dictionary_source src ON src.id = e.source_id
WHERE src.code = 'seed-demo' AND e.headword = 'growth'
  AND NOT EXISTS (SELECT 1 FROM dictionary_sense s2 WHERE s2.entry_id = e.id AND s2.part_of_speech = 'noun' AND s2.definition_en = 'the process of growing or increasing');
INSERT INTO dictionary_entry (source_id, headword, lemma, language, phonetic_uk, phonetic_us, frequency_rank)
SELECT id, 'history', 'history', 'en', 'ˈhɪstri', 'ˈhɪstri', 62 FROM dictionary_source WHERE code = 'seed-demo'
ON CONFLICT (source_id, headword, language) DO NOTHING;
INSERT INTO dictionary_sense (entry_id, part_of_speech, definition_en, definition_zh, example_en, synonyms, antonyms, collocations, sense_order)
SELECT e.id, 'noun', 'the study of past events; the past itself', '历史', 'History teaches valuable lessons.', '{}', '{}', '{"in history"}', 0
FROM dictionary_entry e JOIN dictionary_source src ON src.id = e.source_id
WHERE src.code = 'seed-demo' AND e.headword = 'history'
  AND NOT EXISTS (SELECT 1 FROM dictionary_sense s2 WHERE s2.entry_id = e.id AND s2.part_of_speech = 'noun' AND s2.definition_en = 'the study of past events; the past itself');
INSERT INTO word_form (form, lemma, language, form_type) VALUES ('historical', 'history', 'en', 'derived adjective') ON CONFLICT (form, lemma, language) DO NOTHING;
