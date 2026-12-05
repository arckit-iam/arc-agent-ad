// SPDX-FileCopyrightText: 2026 Dédale Solutions
// SPDX-License-Identifier: EUPL-1.2

package arckit.arcagentad.application;

import arckit.arcagentad.config.AgentConfig;
import arckit.arcagentad.domain.model.ArcSyncEvents.ArcSyncEvent;
import arckit.arcagentad.domain.model.ArcSyncEvents.AssignmentEvent;
import arckit.arcagentad.domain.model.ArcSyncEvents.EntitlementEvent;
import arckit.arcagentad.domain.model.ArcSyncEvents.IdentityEvent;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WefEventMapperTest {

    private final WefEventMapper mapper = new WefEventMapper(new AgentConfig().objectMapper());

    private ArcSyncEvent map(String json) {
        return mapper.map(json).orElseThrow();
    }

    @Test
    void accountCreated_4720_isMappedToIdentityEvent() {
        IdentityEvent event = (IdentityEvent) map("""
                {
                  "EventID": 4720,
                  "TimeCreated": "2026-04-26 10:43:50 +0200",
                  "EventRecordID": 7399275,
                  "Computer": "DC01.iap.local",
                  "StringInserts": ["wef-test-5252", "IAP", "S-1-5-21-1200", "S-1-5-21-500", "administrator", "IAP", "0x69f92"]
                }
                """);

        assertThat(event.id()).isEqualTo("DC01.iap.local_7399275");
        assertThat(event.timestamp()).isEqualTo(OffsetDateTime.parse("2026-04-26T10:43:50+02:00"));
        assertThat(event.eventType()).isEqualTo("CREATED");
        assertThat(event.source()).isEqualTo("activedirectory");
        assertThat(event.system()).isEqualTo("DC01.iap.local");
        assertThat(event.sourceEventId()).isEqualTo(4720);
        assertThat(event.name()).isEqualTo("wef-test-5252");
        assertThat(event.displayName()).isEqualTo("wef-test-5252");
        assertThat(event.externalId()).isEqualTo("S-1-5-21-1200");
        assertThat(event.type()).isEqualTo("user");
        assertThat(event.changedAttributes()).isEmpty();
    }

    @Test
    void accountChanged_4738_usesShiftedInsertsAndReadsChangedAttributes() {
        IdentityEvent event = (IdentityEvent) map("""
                {
                  "EventID": 4738,
                  "TimeCreated": "2026-04-26 10:43:51 +0200",
                  "EventRecordID": 7399276,
                  "Computer": "DC01.iap.local",
                  "Message": "A user account was changed.\\r\\n\\r\\nChanged Attributes:\\r\\n\\tPassword Last Set:\\t26/04/2026 10:43:51\\r\\n\\tDisplay Name:\\t-\\r\\n\\tNew UAC Value:\\t0x10",
                  "StringInserts": ["-", "wef-test-5252", "IAP", "S-1-5-21-1200", "S-1-5-21-500", "administrator", "IAP", "0x69f92"]
                }
                """);

        assertThat(event.eventType()).isEqualTo("MODIFIED");
        assertThat(event.name()).isEqualTo("wef-test-5252");
        assertThat(event.externalId()).isEqualTo("S-1-5-21-1200");
        assertThat(event.changedAttributes()).extracting("name", "newValue").containsExactly(
                org.assertj.core.groups.Tuple.tuple("Password Last Set", "26/04/2026 10:43:51"),
                org.assertj.core.groups.Tuple.tuple("New UAC Value", "0x10"));
    }

    @Test
    void accountEvents_haveTheExpectedEventTypes() {
        assertThat(typeOf(4722)).isEqualTo("ENABLED");
        assertThat(typeOf(4725)).isEqualTo("DISABLED");
        assertThat(typeOf(4726)).isEqualTo("DELETED");
    }

    private String typeOf(int eventId) {
        return ((IdentityEvent) map("""
                {"EventID": %d, "TimeCreated": "2026-04-26 10:00:00 +0200", "EventRecordID": 1, "Computer": "DC01",
                 "StringInserts": ["bob", "IAP", "S-1-5-21-9"]}
                """.formatted(eventId))).eventType();
    }

    @Test
    void groupCreated_4727_isMappedToEntitlementEvent() {
        EntitlementEvent event = (EntitlementEvent) map("""
                {
                  "EventID": 4727,
                  "TimeCreated": "2026-04-26 12:00:00 +0200",
                  "EventRecordID": 8000001,
                  "Computer": "DC01.iap.local",
                  "StringInserts": ["DL-Finance-All", "IAP", "S-1-5-21-2000"]
                }
                """);

        assertThat(event.eventType()).isEqualTo("CREATED");
        assertThat(event.name()).isEqualTo("DL-Finance-All");
        assertThat(event.displayName()).isEqualTo("DL-Finance-All");
        assertThat(event.externalId()).isEqualTo("S-1-5-21-2000");
        assertThat(event.type()).isEqualTo("security-group");
    }

    @Test
    void memberAdded_4728_isMappedToAssignmentEvent() {
        AssignmentEvent event = (AssignmentEvent) map("""
                {
                  "EventID": 4728,
                  "TimeCreated": "2026-04-26 12:01:00 +0200",
                  "EventRecordID": 8000002,
                  "Computer": "DC01.iap.local",
                  "StringInserts": ["CN=wef-test-5252,CN=Users,DC=iap,DC=local", "IAP", "DL-Finance-All", "IAP", "S-1-5-21-1200", "S-1-5-21-2000", "0x12345"]
                }
                """);

        assertThat(event.eventType()).isEqualTo("ADDED");
        assertThat(event.identity().name()).isEqualTo("CN=wef-test-5252,CN=Users,DC=iap,DC=local");
        assertThat(event.identity().displayName()).isEqualTo("wef-test-5252");
        assertThat(event.identity().externalId()).isEqualTo("S-1-5-21-1200");
        assertThat(event.identity().type()).isEqualTo("user");
        assertThat(event.identity().system()).isEqualTo("DC01.iap.local");
        assertThat(event.entitlement().name()).isEqualTo("DL-Finance-All");
        assertThat(event.entitlement().externalId()).isEqualTo("S-1-5-21-2000");
        assertThat(event.entitlement().type()).isEqualTo("security-group");
    }

    @Test
    void memberRemoved_4729_isMappedToRemoved() {
        AssignmentEvent event = (AssignmentEvent) map("""
                {"EventID": 4729, "TimeCreated": "2026-04-26 12:02:00 +0200", "EventRecordID": 3, "Computer": "DC01",
                 "StringInserts": ["bob", "IAP", "G1", "IAP", "S-1", "S-2"]}
                """);

        assertThat(event.eventType()).isEqualTo("REMOVED");
        assertThat(event.identity().displayName()).isEqualTo("bob");
    }

    @Test
    void dashInsert_isReadAsNull() {
        IdentityEvent event = (IdentityEvent) map("""
                {"EventID": 4720, "TimeCreated": "2026-04-26 10:00:00 +0200", "EventRecordID": 1, "Computer": "DC01",
                 "StringInserts": ["bob", "IAP", "-"]}
                """);

        assertThat(event.externalId()).isNull();
    }

    @Test
    void unsupportedEventId_isIgnored() {
        assertThat(mapper.map("""
                {"EventID": 4624, "TimeCreated": "2026-04-26 10:00:00 +0200", "EventRecordID": 1, "Computer": "DC01"}
                """)).isEmpty();
    }

    @Test
    void malformedPayload_isRejected() {
        assertThatThrownBy(() -> mapper.map("pas du json")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> mapper.map("""
                {"EventID": 4720, "TimeCreated": "hier", "EventRecordID": 1, "Computer": "DC01"}
                """)).isInstanceOf(IllegalArgumentException.class);
    }
}
