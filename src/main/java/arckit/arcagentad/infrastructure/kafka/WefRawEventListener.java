// SPDX-FileCopyrightText: 2026 Dédale Solutions
// SPDX-License-Identifier: EUPL-1.2

package arckit.arcagentad.infrastructure.kafka;

import arckit.arcagentad.application.ActiveDirectoryCollectionService;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/** Lit les événements WEF déposés par le collecteur sur le topic technique de l'agent. */
@Component
@ConditionalOnProperty(name = "arc.agent.collection.enabled", havingValue = "true")
public class WefRawEventListener {

    private final ActiveDirectoryCollectionService service;

    public WefRawEventListener(ActiveDirectoryCollectionService service) {
        this.service = service;
    }

    @KafkaListener(topics = "${arc.agent.collection.raw-topic}", groupId = "${arc.agent.collection.consumer-group}")
    public void onMessage(String payload) {
        service.collect(payload);
    }
}
