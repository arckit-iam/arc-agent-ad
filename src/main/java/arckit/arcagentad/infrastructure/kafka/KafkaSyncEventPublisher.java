// SPDX-FileCopyrightText: 2026 Dédale Solutions
// SPDX-License-Identifier: EUPL-1.2

package arckit.arcagentad.infrastructure.kafka;

import arckit.arcagentad.domain.model.ArcSyncEvents.ArcSyncEvent;
import arckit.arcagentad.domain.model.ArcSyncEvents.AssignmentEvent;
import arckit.arcagentad.domain.model.ArcSyncEvents.EntitlementEvent;
import arckit.arcagentad.domain.model.ArcSyncEvents.IdentityEvent;
import arckit.arcagentad.domain.port.SyncEventPublisherPort;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.kafka.core.KafkaTemplate;

import java.util.concurrent.TimeUnit;

/**
 * Publie les événements ARC sur les topics {@code arc.sync.identity}, {@code arc.sync.entitlement} et
 * {@code arc.sync.assignment}. Les clés de message sont celles du contrat (nom lisible de l'identité, nom du
 * droit, couple identité et droit pour une affectation) : les événements d'un même objet restent ordonnés
 * dans une partition.
 */
public class KafkaSyncEventPublisher implements SyncEventPublisherPort {

    private static final long SEND_TIMEOUT_SECONDS = 10;

    private final KafkaTemplate<String, String> kafkaTemplate;
    private final ObjectMapper objectMapper;
    private final String identityTopic;
    private final String entitlementTopic;
    private final String assignmentTopic;

    public KafkaSyncEventPublisher(KafkaTemplate<String, String> kafkaTemplate, ObjectMapper objectMapper,
                                   String identityTopic, String entitlementTopic, String assignmentTopic) {
        this.kafkaTemplate = kafkaTemplate;
        this.objectMapper = objectMapper;
        this.identityTopic = identityTopic;
        this.entitlementTopic = entitlementTopic;
        this.assignmentTopic = assignmentTopic;
    }

    @Override
    public void publish(ArcSyncEvent event) {
        String topic;
        String key;
        switch (event) {
            case IdentityEvent identity -> {
                topic = identityTopic;
                key = identity.displayName();
            }
            case EntitlementEvent entitlement -> {
                topic = entitlementTopic;
                key = entitlement.name();
            }
            case AssignmentEvent assignment -> {
                topic = assignmentTopic;
                key = assignmentKey(assignment);
            }
        }
        try {
            kafkaTemplate.send(topic, key, objectMapper.writeValueAsString(event))
                    .get(SEND_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("sérialisation impossible : id=" + event.id(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("publication interrompue : id=" + event.id(), e);
        } catch (Exception e) {
            throw new IllegalStateException("publication Kafka impossible : id=" + event.id(), e);
        }
    }

    static String assignmentKey(AssignmentEvent event) {
        String identity = event.identity().displayName() != null
                ? event.identity().displayName() : event.identity().name();
        String entitlement = event.entitlement().name();
        return identity != null && entitlement != null ? identity + "_" + entitlement
                : (identity != null ? identity : entitlement);
    }
}
