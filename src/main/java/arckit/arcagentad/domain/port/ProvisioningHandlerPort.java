// SPDX-FileCopyrightText: 2026 Dédale Solutions
// SPDX-License-Identifier: EUPL-1.2

package arckit.arcagentad.domain.port;

import arckit.arcagentad.domain.ProvisioningCommand;

public interface ProvisioningHandlerPort {
    void execute(ProvisioningCommand command, String topic);
}
