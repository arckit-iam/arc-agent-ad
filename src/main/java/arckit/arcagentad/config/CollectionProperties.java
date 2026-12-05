// SPDX-FileCopyrightText: 2026 Dédale Solutions
// SPDX-License-Identifier: EUPL-1.2

package arckit.arcagentad.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Collecte des événements de l'annuaire. Désactivée par défaut : à activer sur une seule instance de l'agent
 * par flux WEF (le groupe de consommateurs est partagé), les autres instances ne font que du provisioning.
 */
@ConfigurationProperties(prefix = "arc.agent.collection")
public record CollectionProperties(
        boolean enabled,
        String rawTopic,
        String consumerGroup,
        Sync sync
) {
    public record Sync(String identity, String entitlement, String assignment) {}
}
