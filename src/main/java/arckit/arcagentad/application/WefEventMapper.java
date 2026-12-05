// SPDX-FileCopyrightText: 2026 Dédale Solutions
// SPDX-License-Identifier: EUPL-1.2

package arckit.arcagentad.application;

import arckit.arcagentad.domain.model.ArcSyncEvents.ArcSyncEvent;
import arckit.arcagentad.domain.model.ArcSyncEvents.AssignmentEvent;
import arckit.arcagentad.domain.model.ArcSyncEvents.ChangedAttribute;
import arckit.arcagentad.domain.model.ArcSyncEvents.EntitlementEvent;
import arckit.arcagentad.domain.model.ArcSyncEvents.IdentityEvent;
import arckit.arcagentad.domain.model.ArcSyncEvents.Reference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * Traduit un événement Windows Security Auditing (transmis par WEF, au format JSON) en événement du contrat
 * ARC. Les identifiants d'événement pris en charge sont ceux des comptes (4720, 4722, 4725, 4726, 4738,
 * 4781), des groupes (4727, 4730, 4731, 4734, 4754, 4758) et des appartenances (4728, 4729, 4732, 4733,
 * 4756, 4757). Les autres sont ignorés.
 *
 * <p>Disposition des {@code StringInserts} :
 * <ul>
 *   <li>comptes 4720, 4722, 4725, 4726 : [0] sAMAccountName, [1] domaine, [2] SID ;</li>
 *   <li>comptes 4738, 4781 : [0] ancien nom, [1] sAMAccountName, [2] domaine, [3] SID ;</li>
 *   <li>groupes : [0] sAMAccountName, [1] domaine, [2] SID ;</li>
 *   <li>appartenances : [0] DN du membre, [2] sAMAccountName du groupe, [4] SID du membre, [5] SID du groupe.</li>
 * </ul>
 */
public class WefEventMapper {

    /** Format de {@code TimeCreated} : {@code 2026-04-26 10:43:50 +0200}. */
    private static final DateTimeFormatter TIME_CREATED_FORMATTER =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss Z", Locale.ROOT);

    private static final String SOURCE = "activedirectory";

    private final ObjectMapper objectMapper;

    public WefEventMapper(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    /**
     * @return l'événement ARC, ou vide si l'identifiant d'événement Windows n'est pas pris en charge
     * @throws IllegalArgumentException si la charge utile n'est pas un événement WEF exploitable
     */
    public Optional<ArcSyncEvent> map(String rawPayload) {
        try {
            JsonNode node = objectMapper.readTree(rawPayload);
            int eventId = node.path("EventID").asInt();
            Family family = familyOf(eventId);
            if (family == null) {
                return Optional.empty();
            }
            String computer = node.path("Computer").asText(null);
            String id = computer + "_" + node.path("EventRecordID").asLong();
            OffsetDateTime timestamp = OffsetDateTime.parse(node.path("TimeCreated").asText(), TIME_CREATED_FORMATTER);
            String eventType = eventTypeOf(eventId);
            JsonNode inserts = node.path("StringInserts");
            List<ChangedAttribute> changes = parseChangedAttributes(node.path("Message").asText(""));

            return Optional.of(switch (family) {
                case IDENTITY -> {
                    boolean modified = eventId == 4738 || eventId == 4781;
                    String sam = insert(inserts, modified ? 1 : 0);
                    yield new IdentityEvent(id, timestamp, eventType, SOURCE, computer, eventId,
                            sam, sam, insert(inserts, modified ? 3 : 2), "user", null, changes);
                }
                case ENTITLEMENT -> {
                    String sam = insert(inserts, 0);
                    yield new EntitlementEvent(id, timestamp, eventType, SOURCE, computer, eventId,
                            sam, sam, insert(inserts, 2), "security-group", null, changes);
                }
                case ASSIGNMENT -> {
                    String memberDn = insert(inserts, 0);
                    String group = insert(inserts, 2);
                    yield new AssignmentEvent(id, timestamp, eventType, SOURCE, computer, eventId,
                            new Reference(memberDn, commonName(memberDn), insert(inserts, 4), "user", computer),
                            new Reference(group, group, insert(inserts, 5), "security-group", computer),
                            null, changes);
                }
            });
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalArgumentException("événement WEF illisible : " + e.getMessage(), e);
        }
    }

    private enum Family { IDENTITY, ENTITLEMENT, ASSIGNMENT }

    private static Family familyOf(int eventId) {
        return switch (eventId) {
            case 4720, 4722, 4725, 4726, 4738, 4781 -> Family.IDENTITY;
            case 4727, 4754, 4730, 4734, 4758, 4731 -> Family.ENTITLEMENT;
            case 4728, 4732, 4756, 4729, 4733, 4757 -> Family.ASSIGNMENT;
            default -> null;
        };
    }

    private static String eventTypeOf(int eventId) {
        return switch (eventId) {
            case 4720, 4727, 4754 -> "CREATED";
            case 4722 -> "ENABLED";
            case 4725 -> "DISABLED";
            case 4726, 4730, 4734, 4758 -> "DELETED";
            case 4738, 4731 -> "MODIFIED";
            case 4781 -> "RENAMED";
            case 4728, 4732, 4756 -> "ADDED";
            case 4729, 4733, 4757 -> "REMOVED";
            default -> "UNKNOWN";
        };
    }

    /** Lit la section « Changed Attributes: » du texte de l'événement ; les valeurs « - » sont ignorées. */
    private static List<ChangedAttribute> parseChangedAttributes(String message) {
        List<ChangedAttribute> changes = new ArrayList<>();
        if (!message.contains("Changed Attributes:")) {
            return changes;
        }
        boolean inSection = false;
        for (String line : message.split("\r?\n")) {
            String trimmed = line.trim();
            if (trimmed.startsWith("Changed Attributes:")) {
                inSection = true;
                continue;
            }
            if (!inSection) {
                continue;
            }
            if (trimmed.isEmpty() || trimmed.endsWith(":")) {
                break;
            }
            String[] parts = line.split(":\t", 2);
            if (parts.length == 2) {
                String value = parts[1].trim();
                if (!"-".equals(value)) {
                    changes.add(new ChangedAttribute(parts[0].trim().replace("\t", ""), null, value));
                }
            }
        }
        return changes;
    }

    private static String insert(JsonNode inserts, int index) {
        if (inserts.isArray() && index < inserts.size()) {
            String value = inserts.get(index).asText();
            return "-".equals(value) ? null : value;
        }
        return null;
    }

    /** Première valeur CN d'un DN : {@code CN=wef-test,CN=Users,DC=iap,DC=local} donne {@code wef-test}. */
    private static String commonName(String dn) {
        if (dn == null) {
            return null;
        }
        if (dn.toUpperCase(Locale.ROOT).startsWith("CN=")) {
            int comma = dn.indexOf(',');
            return comma > 3 ? dn.substring(3, comma) : dn.substring(3);
        }
        return dn;
    }
}
