# arc-agent-ad

Agent Active Directory pour InstantAccessProvider : le **connecteur** d'un annuaire AD. Il exécute les commandes de provisioning et publie les changements de l'annuaire au format commun ARC.

## But

- Consommer les commandes publiées par `arc-publisher` sur `arc.provisioning.*`
- Filtrer strictement sur `targetSystem`
- Exécuter l'opération AD (stub par défaut, extensible)
- Traduire les événements Windows relayés par WEF et les publier sur `arc.sync.identity`, `arc.sync.entitlement` et `arc.sync.assignment` (collecte, désactivée par défaut)

Ce design permet de lancer **1 pod par cible AD** (`ad://AD01`, `ad://AD02`, etc.).

## Collecte

Le collecteur WEF (voir l'annexe de [arc-docs](https://github.com/arckit-iam/arc-docs), document 03) dépose les événements Windows bruts sur un topic technique, `iam.raw.activedirectory`. Quand la collecte est activée, l'agent lit ce topic, traduit chaque événement (comptes 4720, 4722, 4725, 4726, 4738, 4781 ; groupes 4727, 4730, 4731, 4734, 4754, 4758 ; appartenances 4728, 4729, 4732, 4733, 4756, 4757) et le publie sur `arc.sync.*`. Les autres événements sont ignorés ; un événement illisible est journalisé et ignoré.

| Variable | Défaut | Rôle |
|---|---|---|
| `ARC_AGENT_COLLECTION_ENABLED` | `false` | Active la collecte. À activer sur **une seule** instance par flux WEF : le groupe de consommateurs est partagé |
| `ARC_AGENT_COLLECTION_RAW_TOPIC` | `iam.raw.activedirectory` | Topic technique des événements WEF |
| `ARC_AGENT_COLLECTION_CONSUMER_GROUP` | `arc-agent-ad-collection` | Groupe de consommateurs de la collecte |
| `ARC_TOPICS_SYNC_IDENTITY` | `arc.sync.identity` | Topic des identités |
| `ARC_TOPICS_SYNC_ENTITLEMENT` | `arc.sync.entitlement` | Topic des droits |
| `ARC_TOPICS_SYNC_ASSIGNMENT` | `arc.sync.assignment` | Topic des affectations |

L'identifiant d'un événement est `<ordinateur>_<EventRecordID>` : une relecture après redémarrage republie le même identifiant, les consommateurs doivent être idempotents. L'agent remplace `arc-consolidator`, à ne pas faire tourner en même temps.

## Flux

1. Un manager (identity-manager, product-manager) émet un **ordre** de provisioning : sur la file Kafka `arc.orders` ou via l'API `POST /orders` d'`arc-publisher`
2. `arc-publisher` stocke l'ordre puis le publie au bon moment (`executeAt`) sur Kafka
3. `arc-agent-ad` consomme les topics de provisioning
4. L'agent ignore les messages qui ne correspondent pas a son `targetSystem`
5. Pour un compte, l'agent déduit l'OU cible du `accountType` de l'ordre (`AD_ACCOUNT_TYPE_*_OU`) : les managers n'envoient pas de chemin d'annuaire

## Configuration

Variables principales:

- `SPRING_KAFKA_BOOTSTRAP_SERVERS` (default `localhost:9092`)
- `ARC_PROVISIONING_TOPICS` (default `arc.provisioning`)
- `TARGET_SYSTEM` (ex: `ad://AD01`)
- `ARC_AGENT_CONSUMER_GROUP` (ex: `arc-agent-ad-ad01`)
- `ARC_AGENT_DRY_RUN` (`true`/`false`)
- `AD_ACCOUNT_TYPE_STANDARD_OU`, `AD_ACCOUNT_TYPE_ADMIN_OU`, `AD_ACCOUNT_TYPE_SERVICE_ACCOUNT_OU` : OU (DN complet) des comptes selon leur type ; un type non configuré est refusé

### Certificats (LDAPS)

L'image n'embarque aucune autorité de certification. Pour joindre un annuaire en LDAPS avec une CA privée, fournir son propre truststore JKS (monté en volume) :

```bash
docker run -v ./ca.jks:/certs/ca.jks:ro \
  -e JAVA_OPTS="-Djavax.net.ssl.trustStore=/certs/ca.jks -Djavax.net.ssl.trustStorePassword=changeit" \
  ghcr.io/arckit-iam/arc-agent-ad:stable
```

Le truststore doit contenir la CA de l'annuaire ; il remplace celui de la JVM, il faut donc y inclure aussi les CA publiques si l'agent en a besoin.
## Lancement local

```bash
mvn spring-boot:run
```

## Build

```bash
mvn clean package
```

## Deploiement Kubernetes (1 pod par target)

Le chart Helm `arc-agent-ad` (dépôt GitOps privé) supporte une liste `targets`.
Chaque entree genere un Deployment dedie avec son `TARGET_SYSTEM` et son `consumerGroup`.

## Documentation

La documentation d'architecture de la plateforme est dans le dépôt [arc-docs](https://github.com/arckit-iam/arc-docs) :

- [Architecture globale](https://github.com/arckit-iam/arc-docs/blob/main/docs/02-architecture-globale.md).
- [Collecte Active Directory](https://github.com/arckit-iam/arc-docs/blob/main/docs/03-collecte-ad.md).

Le déploiement GitOps (Helm, FluxCD) est géré dans un dépôt privé. L'intégration et la mise en production de la plateforme sont proposées par Dédale Solutions en **service payant** : pour en discuter, contactez-nous à [etiennsalle@gmail.com](mailto:etiennsalle@gmail.com).

## Licence

Copyright © 2026 Dédale Solutions

Licensed under the EUPL

Ce projet est distribué sous la licence [EUPL-1.2](LICENSE) (European Union Public Licence v. 1.2).
