// SPDX-FileCopyrightText: 2026 Dédale Solutions
// SPDX-License-Identifier: EUPL-1.2

package arckit.arcagentad.config;

import arckit.arcagentad.application.ActiveDirectoryCollectionService;
import arckit.arcagentad.application.WefEventMapper;
import arckit.arcagentad.domain.port.SyncEventPublisherPort;
import arckit.arcagentad.infrastructure.kafka.KafkaSyncEventPublisher;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.core.KafkaTemplate;

@Configuration
@EnableConfigurationProperties(CollectionProperties.class)
@ConditionalOnProperty(name = "arc.agent.collection.enabled", havingValue = "true")
public class CollectionConfig {

    @Bean
    public WefEventMapper wefEventMapper(ObjectMapper objectMapper) {
        return new WefEventMapper(objectMapper);
    }

    @Bean
    public SyncEventPublisherPort syncEventPublisher(KafkaTemplate<String, String> kafkaTemplate,
                                                     ObjectMapper objectMapper, CollectionProperties properties) {
        CollectionProperties.Sync sync = properties.sync();
        return new KafkaSyncEventPublisher(kafkaTemplate, objectMapper,
                sync.identity(), sync.entitlement(), sync.assignment());
    }

    @Bean
    public ActiveDirectoryCollectionService activeDirectoryCollectionService(WefEventMapper mapper,
                                                                             SyncEventPublisherPort publisher) {
        return new ActiveDirectoryCollectionService(mapper, publisher);
    }
}
