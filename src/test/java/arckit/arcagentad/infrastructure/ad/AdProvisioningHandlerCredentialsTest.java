// SPDX-FileCopyrightText: 2026 Dédale Solutions
// SPDX-License-Identifier: EUPL-1.2

package arckit.arcagentad.infrastructure.ad;

import arckit.arcagentad.application.CredentialService;
import arckit.arcagentad.config.AgentProperties;
import arckit.arcagentad.config.CredentialProperties;
import arckit.arcagentad.domain.port.CredentialMailerPort;
import arckit.arcagentad.domain.port.SecretStorePort;
import arckit.arcagentad.domain.ProvisioningCommand;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.ldap.NameAlreadyBoundException;
import org.springframework.ldap.core.LdapTemplate;

import javax.naming.directory.Attributes;
import javax.naming.directory.ModificationItem;
import javax.naming.ldap.LdapName;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

class AdProvisioningHandlerCredentialsTest {

    private static final String IDENTITY_TOPIC = "arc.provisioning.identity";

    private LdapTemplate ldapTemplate;
    private SecretStorePort store;
    private CredentialMailerPort mailer;
    private AdProvisioningHandler handler;

    @BeforeEach
    void setUp() {
        ldapTemplate = mock(LdapTemplate.class);
        store = mock(SecretStorePort.class);
        mailer = mock(CredentialMailerPort.class);
        AgentProperties.Ad ad = new AgentProperties.Ad(
                "ldaps://localhost:636", "DC=corp,DC=local", "cn=svc", "secret", "OU=Users,DC=corp,DC=local",
                "OU=Tier0,DC=corp,DC=local", "OU=Tier1,DC=corp,DC=local", "OU=Tier2,DC=corp,DC=local",
                Map.of("standard", "OU=Standard,DC=corp,DC=local", "service-account", "OU=Svc,DC=corp,DC=local"));
        AgentProperties properties = new AgentProperties("ad://AD01",
                new AgentProperties.Topics(IDENTITY_TOPIC, "a", "e"), false, ad);
        CredentialService credentials = new CredentialService(
                new CredentialProperties(true, 24, List.of("service-account"), null, null), store, mailer);
        handler = new AdProvisioningHandler(properties, ldapTemplate, credentials);
    }

    private static ProvisioningCommand command(String action, String accountType, String... nameValue) {
        List<ProvisioningCommand.ChangedAttribute> attrs = new java.util.ArrayList<>();
        for (int i = 0; i < nameValue.length; i += 2) {
            attrs.add(new ProvisioningCommand.ChangedAttribute(nameValue[i], null, nameValue[i + 1]));
        }
        return new ProvisioningCommand("order-1", action, "jdupont", "Jean Dupont", "ad://AD01",
                null, null, null, attrs, null, "account:jdupont", "user", accountType, null, null);
    }

    @Test
    void createUser_setsAPasswordToChange_thenMailsIt() {
        handler.execute(command("CREATE", "standard", "arc.notify.temporaryEmail", "jean@gmail.com", "email", "j@acme.fr"),
                IDENTITY_TOPIC);

        InOrder order = inOrder(ldapTemplate, mailer);
        order.verify(ldapTemplate).bind(any(LdapName.class), isNull(), any(Attributes.class));
        ArgumentCaptor<ModificationItem[]> mods = ArgumentCaptor.forClass(ModificationItem[].class);
        order.verify(ldapTemplate, org.mockito.Mockito.atLeast(3)).modifyAttributes(any(LdapName.class), mods.capture());
        order.verify(mailer).sendCredentials(eq("jean@gmail.com"), eq("jdupont"), eq("Jean Dupont"), anyString(), eq(false));

        List<String> ids = mods.getAllValues().stream().map(m -> m[0].getAttribute().getID()).toList();
        assertThat(ids).startsWith("unicodePwd", "pwdLastSet").contains("mail").doesNotContain("arc.notify.temporaryEmail");
        byte[] encoded = (byte[]) uncheckedGet(mods.getAllValues().get(0)[0]);
        assertThat(new String(encoded, StandardCharsets.UTF_16LE)).startsWith("\"").endsWith("\"").hasSize(26);
        verify(store, never()).store(anyString(), anyString(), anyString(), anyString(), any());
    }

    @Test
    void createServiceAccount_storesInTheVault_andDoesNotForcePasswordChange() {
        handler.execute(command("CREATE", "service-account", "arc.tenant", "acme", "arc.product", "erp"), IDENTITY_TOPIC);

        verify(store).store(eq("acme"), eq("erp"), eq("jdupont"), anyString(), eq("order-1"));
        ArgumentCaptor<ModificationItem[]> mods = ArgumentCaptor.forClass(ModificationItem[].class);
        verify(ldapTemplate).modifyAttributes(any(LdapName.class), mods.capture());
        assertThat(mods.getValue()[0].getAttribute().getID()).isEqualTo("unicodePwd");
        verify(mailer, never()).sendCredentials(anyString(), anyString(), anyString(), anyString(), anyBoolean());
    }

    @Test
    void vaultFailure_abortsBeforeTouchingTheDirectory() {
        doThrow(new arckit.arcagentad.domain.CredentialDeliveryException("coffre KO"))
                .when(store).store(anyString(), anyString(), anyString(), anyString(), any());

        assertThatThrownBy(() -> handler.execute(
                command("CREATE", "service-account", "arc.tenant", "acme", "arc.product", "erp"), IDENTITY_TOPIC))
                .isInstanceOf(arckit.arcagentad.domain.CredentialDeliveryException.class);
        verify(ldapTemplate, never()).bind(any(LdapName.class), any(), any(Attributes.class));
    }

    @Test
    void replayedCreate_realignsThePasswordOfTheExistingAccount() {
        doThrow(new NameAlreadyBoundException(new javax.naming.NameAlreadyBoundException("x")))
                .when(ldapTemplate).bind(any(LdapName.class), isNull(), any(Attributes.class));

        handler.execute(command("CREATE", "standard", "arc.notify.managerEmail", "boss@acme.fr"), IDENTITY_TOPIC);

        verify(ldapTemplate, org.mockito.Mockito.atLeastOnce()).modifyAttributes(any(LdapName.class), any(ModificationItem[].class));
        verify(mailer).sendCredentials(eq("boss@acme.fr"), anyString(), anyString(), anyString(), eq(true));
    }

    @Test
    void modifyWithResetFlag_issuesANewPassword() {
        handler.execute(command("MODIFY", "standard", "arc.resetPassword", "true", "arc.notify.email", "j@acme.fr"),
                IDENTITY_TOPIC);

        verify(mailer).sendCredentials(eq("j@acme.fr"), anyString(), anyString(), anyString(), eq(false));
    }

    @Test
    void modifyWithoutResetFlag_neverTouchesThePassword() {
        handler.execute(command("MODIFY", "standard", "arc.notify.email", "j@acme.fr", "title", "DSI"), IDENTITY_TOPIC);

        ArgumentCaptor<ModificationItem[]> mods = ArgumentCaptor.forClass(ModificationItem[].class);
        verify(ldapTemplate).modifyAttributes(any(LdapName.class), mods.capture());
        assertThat(mods.getValue()[0].getAttribute().getID()).isEqualTo("title");
        verify(mailer, never()).sendCredentials(anyString(), anyString(), anyString(), anyString(), anyBoolean());
    }

    private static Object uncheckedGet(ModificationItem item) {
        try {
            return item.getAttribute().get();
        } catch (javax.naming.NamingException e) {
            throw new IllegalStateException(e);
        }
    }
}
