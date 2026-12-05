// SPDX-FileCopyrightText: 2026 Dédale Solutions
// SPDX-License-Identifier: EUPL-1.2

package arckit.arcagentad.domain.port;

import arckit.arcagentad.domain.model.ArcSyncEvents.ArcSyncEvent;

/** Publie un événement du contrat ARC sur le bus. Lève une exception si la publication n'est pas acquittée. */
public interface SyncEventPublisherPort {

    void publish(ArcSyncEvent event);
}
