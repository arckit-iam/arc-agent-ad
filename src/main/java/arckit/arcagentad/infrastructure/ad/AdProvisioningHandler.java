// SPDX-FileCopyrightText: 2026 Dédale Solutions
// SPDX-License-Identifier: EUPL-1.2

package arckit.arcagentad.infrastructure.ad;

import arckit.arcagentad.application.CredentialService;
import arckit.arcagentad.config.AgentProperties;
import arckit.arcagentad.domain.ProvisioningCommand;
import arckit.arcagentad.domain.port.ProvisioningHandlerPort;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.ldap.NameAlreadyBoundException;
import org.springframework.ldap.core.LdapTemplate;
import org.springframework.ldap.support.LdapNameBuilder;
import org.springframework.stereotype.Component;

import javax.naming.directory.*;
import javax.naming.ldap.LdapName;
import java.nio.charset.StandardCharsets;
import java.util.Map;

@Component
public class AdProvisioningHandler implements ProvisioningHandlerPort {

    private static final Logger log = LoggerFactory.getLogger(AdProvisioningHandler.class);

    private final AgentProperties properties;
    private final LdapTemplate ldapTemplate;
    private final CredentialService credentials;

    public AdProvisioningHandler(AgentProperties properties, LdapTemplate ldapTemplate) {
        this(properties, ldapTemplate, CredentialService.disabled());
    }

    @Autowired
    public AdProvisioningHandler(AgentProperties properties, LdapTemplate ldapTemplate,
                                 CredentialService credentials) {
        this.properties = properties;
        this.ldapTemplate = ldapTemplate;
        this.credentials = credentials;
    }

    @Override
    public void execute(ProvisioningCommand command, String topic) {
        if (properties.dryRun()) {
            log.info("[DRY-RUN] orderId={} action={} topic={} identity={} targetSystem={} executeAt={}",
                    command.orderId(), command.action(), topic, command.identityName(),
                    command.targetSystem(), command.executeAt());
            return;
        }

        log.info("Execution AD orderId={} action={} topic={} identity={}",
                command.orderId(), command.action(), topic, command.identityId());

        AgentProperties.Topics topics = properties.topics();
        String action = command.action() != null ? command.action().toUpperCase() : "";

        if (topic.equals(topics.identity())) {
            switch (action) {
                case "CREATE" -> createUser(command);
                case "MODIFY" -> modifyUser(command);
                case "DELETE" -> deleteUser(command);
                default -> log.warn("Action inconnue sur topic identity: action={} orderId={}", command.action(), command.orderId());
            }
        } else if (topic.equals(topics.assignment())) {
            switch (action) {
                case "CREATE" -> addGroupMember(command);
                case "DELETE" -> removeGroupMember(command);
                default -> log.warn("Action inconnue sur topic assignment: action={} orderId={}", command.action(), command.orderId());
            }
        } else if (topic.equals(topics.entitlement())) {
            switch (action) {
                case "CREATE" -> createGroup(command);
                case "MODIFY" -> modifyGroup(command);
                case "DELETE" -> deleteGroup(command);
                default -> log.warn("Action inconnue sur topic entitlement: action={} orderId={}", command.action(), command.orderId());
            }
        } else {
            log.warn("Topic inconnu ignore: topic={} orderId={}", topic, command.orderId());
        }
    }

    private void createUser(ProvisioningCommand command) {
        LdapName dn = userDn(command.accountType(), command.identityId());
        Attributes attrs = new BasicAttributes(true);
        Attribute objClass = new BasicAttribute("objectClass");
        objClass.add("top");
        objClass.add("person");
        objClass.add("organizationalPerson");
        objClass.add("user");
        attrs.put(objClass);
        attrs.put(new BasicAttribute("sAMAccountName", command.identityId()));
        attrs.put(new BasicAttribute("cn", command.identityId()));
        if (command.identityName() != null && !command.identityName().isBlank()) {
            attrs.put(new BasicAttribute("displayName", command.identityName()));
        }
        // Identifiants préparés avant l'annuaire : un coffre ou un acheminement KO fait échouer l'ordre sans compte orphelin.
        CredentialService.Issued issued = credentials.issue(command);
        try {
            ldapTemplate.bind(dn, null, attrs);
            log.info("Utilisateur cree: dn={}", dn);
        } catch (NameAlreadyBoundException e) {
            if (issued == null) {
                throw e;
            }
            // Rejeu d'un ordre : on réaligne l'annuaire sur le secret qui vient d'être écrit/remis.
            log.info("Utilisateur deja present, mot de passe reinitialise: dn={}", dn);
        }
        if (issued != null) {
            setPassword(dn, issued);
        }
        applyAttributesSafely(dn, command);
        credentials.deliver(issued);
    }

    private void modifyUser(ProvisioningCommand command) {
        LdapName dn = userDn(command.accountType(), command.identityId());
        CredentialService.Issued issued = credentials.isResetRequested(command) ? credentials.issue(command) : null;
        if (issued != null) {
            setPassword(dn, issued);
        }
        applyAttributesSafely(dn, command);
        credentials.deliver(issued);
    }

    /**
     * Pose le mot de passe ({@code unicodePwd}, exige LDAPS) ; pour un compte utilisateur, force le changement à la
     * première connexion ({@code pwdLastSet=0}).
     */
    private void setPassword(LdapName dn, CredentialService.Issued issued) {
        byte[] encoded = ("\"" + issued.password() + "\"").getBytes(StandardCharsets.UTF_16LE);
        ldapTemplate.modifyAttributes(dn, new ModificationItem[]{
                new ModificationItem(DirContext.REPLACE_ATTRIBUTE, new BasicAttribute("unicodePwd", encoded))});
        if (issued.mustChange()) {
            ldapTemplate.modifyAttributes(dn, new ModificationItem[]{
                    new ModificationItem(DirContext.REPLACE_ATTRIBUTE, new BasicAttribute("pwdLastSet", "0"))});
        }
        log.info("Mot de passe pose: dn={} kind={}", dn, issued.kind());
    }

    private static final java.util.Map<String, String> ATTR_MAPPING = java.util.Map.of(
            "email", "mail",
            "firstname", "givenName",
            "lastname", "sn",
            "phone", "telephoneNumber",
            "mobile", "mobile",
            "title", "title",
            "department", "department",
            "company", "company"
    );

    /** Attribut d'état envoyé par ARC : activer ou désactiver le compte (ordre {@code MODIFY}, ou création désactivée). */
    static final String ACCOUNT_ENABLED = "accountEnabled";
    private static final String USER_ACCOUNT_CONTROL = "userAccountControl";
    /** NORMAL_ACCOUNT, et NORMAL_ACCOUNT + ACCOUNTDISABLE. */
    private static final String UAC_ENABLED = "512";
    private static final String UAC_DISABLED = "514";

    private void applyAttributesSafely(LdapName dn, ProvisioningCommand command) {
        if (command.attributes() == null) return;
        command.attributes().stream()
                .filter(a -> a.newValue() != null && !CredentialService.isRoutingAttribute(a.name()))
                .forEach(a -> {
                    String ldapAttr;
                    String value;
                    if (ACCOUNT_ENABLED.equalsIgnoreCase(a.name())) {
                        ldapAttr = USER_ACCOUNT_CONTROL;
                        value = Boolean.parseBoolean(a.newValue().toString()) ? UAC_ENABLED : UAC_DISABLED;
                    } else {
                        ldapAttr = ATTR_MAPPING.getOrDefault(a.name(), a.name());
                        value = a.newValue().toString();
                    }
                    try {
                        ModificationItem mod = new ModificationItem(
                                DirContext.REPLACE_ATTRIBUTE,
                                new BasicAttribute(ldapAttr, value));
                        ldapTemplate.modifyAttributes(dn, new ModificationItem[]{mod});
                    } catch (Exception e) {
                        log.warn("Attribut ignore (schema inconnu?): name={} ldapAttr={} dn={} error={}", a.name(), ldapAttr, dn, e.getMessage());
                    }
                });
    }

    private void deleteUser(ProvisioningCommand command) {
        LdapName dn = userDn(command.accountType(), command.identityId());
        ldapTemplate.unbind(dn);
        log.info("Utilisateur supprime: dn={}", dn);
    }

    private String resolveEntitlementId(ProvisioningCommand command) {
        // Pour les événements entitlement plats, externalId/name sont à la racine → mappés sur identityId
        return firstNonBlank(command.entitlementId(), command.identityId());
    }

    private String resolveEntitlementName(ProvisioningCommand command) {
        return firstNonBlank(command.entitlementName(), command.identityName());
    }

    private LdapName resolveGroupDn(ProvisioningCommand command) {
        return LdapNameBuilder.newInstance(resolveGroupOu(command))
                .add("CN", resolveEntitlementId(command))
                .build();
    }

    private String resolveGroupOu(ProvisioningCommand command) {
        return switch (command.scope() != null ? command.scope().toUpperCase() : "") {
            case "TIER0" -> properties.ad().tier0Ou();
            case "TIER1" -> properties.ad().tier1Ou();
            case "TIER2" -> properties.ad().tier2Ou();
            default -> {
                log.warn("Scope inconnu '{}', fallback sur Tier2 pour orderId={}", command.scope(), command.orderId());
                yield properties.ad().tier2Ou();
            }
        };
    }

    private void addGroupMember(ProvisioningCommand command) {
        LdapName groupDn = resolveGroupDnFromAssignment(command);
        LdapName userDn = resolveUserDnFromAssignment(command);
        ModificationItem mod = new ModificationItem(
                DirContext.ADD_ATTRIBUTE,
                new BasicAttribute("member", userDn.toString())
        );
        ldapTemplate.modifyAttributes(groupDn, new ModificationItem[]{mod});
        log.info("Membre ajoute: user={} group={}", userDn, groupDn);
    }

    private void removeGroupMember(ProvisioningCommand command) {
        LdapName groupDn = resolveGroupDnFromAssignment(command);
        LdapName userDn = resolveUserDnFromAssignment(command);
        ModificationItem mod = new ModificationItem(
                DirContext.REMOVE_ATTRIBUTE,
                new BasicAttribute("member", userDn.toString())
        );
        ldapTemplate.modifyAttributes(groupDn, new ModificationItem[]{mod});
        log.info("Membre retire: user={} group={}", userDn, groupDn);
    }

    private LdapName resolveUserDnFromAssignment(ProvisioningCommand command) {
        String cn = command.identity() != null
                ? firstNonBlank(command.identity().externalId(), command.identity().name(), command.identity().displayName(), command.identityId())
                : command.identityId();
        return userDn(command.identity() != null ? command.identity().accountType() : null, cn);
    }

    /**
     * Construit le DN d'un compte selon son type métier : l'OU cible vient de la configuration de
     * l'agent ({@code arc.agent.ad.account-type-ous}), jamais de l'ordre. Sans type, on retombe sur
     * {@code users-ou} ; un type non configuré est refusé plutôt que d'être rangé au mauvais endroit.
     */
    LdapName userDn(String accountType, String cn) {
        return LdapNameBuilder.newInstance(resolveUserOu(accountType)).add("CN", cn).build();
    }

    private String resolveUserOu(String accountType) {
        if (accountType == null || accountType.isBlank()) {
            String fallback = properties.ad().usersOu();
            if (fallback == null || fallback.isBlank()) {
                throw new IllegalArgumentException("Type de compte absent et aucune OU par défaut (users-ou) configurée");
            }
            return fallback;
        }
        Map<String, String> ous = properties.ad().accountTypeOus();
        String ou = ous == null ? null : ous.entrySet().stream()
                .filter(e -> e.getKey().equalsIgnoreCase(accountType.trim()))
                .map(Map.Entry::getValue)
                .findFirst().orElse(null);
        if (ou == null || ou.isBlank()) {
            throw new IllegalArgumentException("Type de compte inconnu de l'agent: " + accountType);
        }
        return ou;
    }

    private LdapName resolveGroupDnFromAssignment(ProvisioningCommand command) {
        String cn = command.entitlement() != null
                ? firstNonBlank(command.entitlement().externalId(), command.entitlement().name(), command.entitlement().displayName(), command.entitlementId())
                : command.entitlementId();
        return LdapNameBuilder.newInstance(resolveGroupOu(command)).add("CN", cn).build();
    }

    private void createGroup(ProvisioningCommand command) {
        LdapName dn = resolveGroupDn(command);
        String id = resolveEntitlementId(command);
        String displayName = resolveEntitlementName(command);
        Attributes attrs = new BasicAttributes(true);
        Attribute objClass = new BasicAttribute("objectClass");
        objClass.add("top");
        objClass.add("group");
        attrs.put(objClass);
        attrs.put(new BasicAttribute("sAMAccountName", id));
        attrs.put(new BasicAttribute("cn", id));
        if (displayName != null && !displayName.isBlank()) {
            attrs.put(new BasicAttribute("displayName", displayName));
        }
        ldapTemplate.bind(dn, null, attrs);
        log.info("Groupe cree: dn={}", dn);
    }

    private void modifyGroup(ProvisioningCommand command) {
        LdapName dn = resolveGroupDn(command);
        if (command.attributes() != null) {
            ModificationItem[] mods = command.attributes().stream()
                    .filter(a -> a.newValue() != null)
                    .map(a -> new ModificationItem(
                            DirContext.REPLACE_ATTRIBUTE,
                            new BasicAttribute(a.name(), a.newValue().toString())))
                    .toArray(ModificationItem[]::new);
            ldapTemplate.modifyAttributes(dn, mods);
            log.info("Groupe modifie: dn={}", dn);
        }
    }

    private void deleteGroup(ProvisioningCommand command) {
        LdapName dn = resolveGroupDn(command);
        ldapTemplate.unbind(dn);
        log.info("Groupe supprime: dn={}", dn);
    }

    private static String firstNonBlank(String... values) {
        if (values == null) {
            return null;
        }
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                return value;
            }
        }
        return null;
    }
}

