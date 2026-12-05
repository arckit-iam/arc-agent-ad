// SPDX-FileCopyrightText: 2026 Dédale Solutions
// SPDX-License-Identifier: EUPL-1.2

package arckit.arcagentad.application;

import arckit.arcagentad.domain.model.ArcSyncEvents.ArcSyncEvent;
import arckit.arcagentad.domain.port.SyncEventPublisherPort;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Optional;

/**
 * Collecte côté Active Directory : traduit chaque événement WEF reçu en événement du contrat ARC et le publie
 * sur {@code arc.sync.*}. Un événement illisible est journalisé et ignoré (il ne bloque pas la partition) ; un
 * échec de publication est remonté pour que la lecture soit rejouée.
 */
public class ActiveDirectoryCollectionService {

    private static final Logger log = LoggerFactory.getLogger(ActiveDirectoryCollectionService.class);

    private final WefEventMapper mapper;
    private final SyncEventPublisherPort publisher;

    public ActiveDirectoryCollectionService(WefEventMapper mapper, SyncEventPublisherPort publisher) {
        this.mapper = mapper;
        this.publisher = publisher;
    }

    public void collect(String rawPayload) {
        Optional<ArcSyncEvent> event;
        try {
            event = mapper.map(rawPayload);
        } catch (IllegalArgumentException e) {
            log.warn("Événement WEF ignoré : {}", e.getMessage());
            return;
        }
        if (event.isEmpty()) {
            log.debug("Événement WEF non pris en charge, ignoré");
            return;
        }
        publisher.publish(event.get());
        log.info("Événement publié : {}", event.get().id());
    }
}
