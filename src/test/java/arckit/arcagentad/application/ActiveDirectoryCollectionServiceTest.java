// SPDX-FileCopyrightText: 2026 Dédale Solutions
// SPDX-License-Identifier: EUPL-1.2

package arckit.arcagentad.application;

import arckit.arcagentad.config.AgentConfig;
import arckit.arcagentad.domain.model.ArcSyncEvents.IdentityEvent;
import arckit.arcagentad.domain.port.SyncEventPublisherPort;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

class ActiveDirectoryCollectionServiceTest {

    private static final String ACCOUNT_CREATED = """
            {"EventID": 4720, "TimeCreated": "2026-04-26 10:43:50 +0200", "EventRecordID": 1, "Computer": "DC01",
             "StringInserts": ["bob", "IAP", "S-1"]}
            """;

    private final SyncEventPublisherPort publisher = mock(SyncEventPublisherPort.class);
    private final ActiveDirectoryCollectionService service = new ActiveDirectoryCollectionService(
            new WefEventMapper(new AgentConfig().objectMapper()), publisher);

    @Test
    void supportedEvent_isPublished() {
        service.collect(ACCOUNT_CREATED);

        org.mockito.ArgumentCaptor<IdentityEvent> captor = org.mockito.ArgumentCaptor.forClass(IdentityEvent.class);
        verify(publisher).publish(captor.capture());
        assertThat(captor.getValue().name()).isEqualTo("bob");
    }

    @Test
    void unsupportedOrMalformedEvent_isSkipped() {
        service.collect("""
                {"EventID": 4624, "TimeCreated": "2026-04-26 10:00:00 +0200", "EventRecordID": 1, "Computer": "DC01"}
                """);
        service.collect("pas du json");

        verify(publisher, never()).publish(any());
    }

    @Test
    void publicationFailure_isPropagatedSoThatTheEventIsReplayed() {
        doThrow(new IllegalStateException("kafka indisponible")).when(publisher).publish(any());

        assertThatThrownBy(() -> service.collect(ACCOUNT_CREATED)).isInstanceOf(IllegalStateException.class);
    }
}
