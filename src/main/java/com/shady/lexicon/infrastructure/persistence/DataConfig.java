package com.shady.lexicon.infrastructure.persistence;

import com.shady.lexicon.application.DictionaryRepository;
import com.shady.lexicon.application.EmbeddingPort;
import com.shady.lexicon.infrastructure.embedding.HashEmbeddingClient;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

/**
 * Selects the dictionary store:
 *   LEXICON_DATA_MODE=jdbc (default) -> PostgreSQL via JdbcDictionaryRepository
 *   LEXICON_DATA_MODE=seed           -> in-memory seed entries, no database
 *                                       (also set SPRING_FLYWAY_ENABLED=false)
 *
 * In seed mode, hash-demo embeddings (EMBEDDING_MODE=hash) are precomputed
 * in memory so hybrid retrieval demos offline; provider embeddings have
 * no stored seed vectors and vector search stays empty there.
 */
@Configuration
public class DataConfig {

    @Bean
    public DictionaryRepository dictionaryRepository(
            JdbcTemplate jdbc,
            EmbeddingPort embeddingPort,
            ObjectProvider<PlatformTransactionManager> txManager,
            @Value("${lexicon.data.mode:jdbc}") String mode,
            @Value("${lexicon.embedding.dimension:1024}") int dimension,
            @Value("${lexicon.vector.ef-search:100}") int efSearch) {
        if ("seed".equalsIgnoreCase(mode)) {
            return embeddingPort instanceof HashEmbeddingClient hash
                    ? new InMemorySeedDictionaryRepository(hash)
                    : new InMemorySeedDictionaryRepository();
        }
        return new JdbcDictionaryRepository(jdbc, dimension, efSearch,
                txManager.getIfAvailable());
    }
}
