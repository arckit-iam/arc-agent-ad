// SPDX-FileCopyrightText: 2026 Dédale Solutions
// SPDX-License-Identifier: EUPL-1.2

package arckit.arcagentad.infrastructure.kafka;

import arckit.arcagentad.config.AgentConfig;
import arckit.arcagentad.domain.model.ArcSyncEvents.AssignmentEvent;
import arckit.arcagentad.domain.model.ArcSyncEvents.EntitlementEvent;
import arckit.arcagentad.domain.model.ArcSyncEvents.IdentityEvent;
import arckit.arcagentad.domain.model.ArcSyncEvents.Reference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class KafkaSyncEventPublisherTest {

    private static final OffsetDateTime T = OffsetDateTime.parse("2026-04-26T10:43:50+02:00");

    @SuppressWarnings("unchecked")
    private final KafkaTemplate<String, String> template = mock(KafkaTemplate.class);
    private final ObjectMapper objectMapper = new AgentConfig().objectMapper();
    private final KafkaSyncEventPublisher publisher = new KafkaSyncEventPublisher(template, objectMapper,
            "arc.sync.identity", "arc.sync.entitlement", "arc.sync.assignment");

    @SuppressWarnings("unchecked")
    private void acknowledgeSends() {
        SendResult<String, String> ack = mock(SendResult.class);
        when(template.send(anyString(), anyString(), anyString())).thenReturn(CompletableFuture.completedFuture(ack));
    }

    @Test
    void identity_isPublishedOnIdentityTopic_withDisplayNameAsKey() throws Exception {
        acknowledgeSends();

        publisher.publish(new IdentityEvent("DC01_1", T, "CREATED", "activedirectory", "DC01", 4720,
                "bob", "bob", "S-1", "user", null, List.of()));

        ArgumentCaptor<String> json = ArgumentCaptor.forClass(String.class);
        verify(template).send(eq("arc.sync.identity"), eq("bob"), json.capture());
        JsonNode node = objectMapper.readTree(json.getValue());
        assertThat(node.path("id").asText()).isEqualTo("DC01_1");
        assertThat(node.path("eventType").asText()).isEqualTo("CREATED");
        assertThat(node.path("timestamp").asText()).isEqualTo("2026-04-26T10:43:50+02:00");
        assertThat(node.path("sourceEventId").asInt()).isEqualTo(4720);
        assertThat(node.has("changedAttributes")).isTrue();
    }

    @Test
    void entitlement_isPublishedOnEntitlementTopic_withNameAsKey() {
        acknowledgeSends();

        publisher.publish(new EntitlementEvent("DC01_2", T, "CREATED", "activedirectory", "DC01", 4727,
                "DL-Finance", "DL-Finance", "S-2", "security-group", null, List.of()));

        verify(template).send(eq("arc.sync.entitlement"), eq("DL-Finance"), anyString());
    }

    @Test
    void assignment_isPublishedOnAssignmentTopic_withIdentityAndEntitlementAsKey() {
        acknowledgeSends();

        publisher.publish(new AssignmentEvent("DC01_3", T, "ADDED", "activedirectory", "DC01", 4728,
                new Reference("CN=bob,CN=Users", "bob", "S-1", "user", "DC01"),
                new Reference("DL-Finance", "DL-Finance", "S-2", "security-group", "DC01"),
                null, List.of()));

        verify(template).send(eq("arc.sync.assignment"), eq("bob_DL-Finance"), anyString());
    }

    @Test
    void unacknowledgedSend_isReportedAsFailure() {
        CompletableFuture<SendResult<String, String>> failed = new CompletableFuture<>();
        failed.completeExceptionally(new RuntimeException("broker indisponible"));
        when(template.send(anyString(), anyString(), anyString())).thenReturn(failed);

        assertThatThrownBy(() -> publisher.publish(new IdentityEvent("DC01_4", T, "CREATED", "activedirectory",
                "DC01", 4720, "bob", "bob", null, "user", null, List.of())))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("DC01_4");
    }
}
