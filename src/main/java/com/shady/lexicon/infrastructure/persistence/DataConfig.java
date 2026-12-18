package com.shady.lexicon.infrastructure.persistence;

import com.shady.lexicon.application.DictionaryRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Selects the dictionary store:
 *   LEXICON_DATA_MODE=jdbc (default) -> PostgreSQL via JdbcDictionaryRepository
 *   LEXICON_DATA_MODE=seed           -> in-memory seed entries, no database
 *                                       (also set SPRING_FLYWAY_ENABLED=false)
 */
@Configuration
public class DataConfig {

    @Bean
    public DictionaryRepository dictionaryRepository(
            JdbcTemplate jdbc,
            @Value("${lexicon.data.mode:jdbc}") String mode) {
        if ("seed".equalsIgnoreCase(mode)) {
            return new InMemorySeedDictionaryRepository();
        }
        return new JdbcDictionaryRepository(jdbc);
    }
}
