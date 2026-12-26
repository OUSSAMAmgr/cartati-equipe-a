# CARTATI · Équipe A : Commerçant et banque acquéreur

**Rôle dans le paiement** : le commerçant envoie la demande d'autorisation au switch et affiche le résultat

## Services de ce dépôt
- `acquirer-service` : commerçants, paiements, statuts (EN_ATTENTE jamais AUTORISEE par défaut), OTP, annulations, remboursements, relevés

Ports : acquirer-service 8082

## Dépendances
- **cartati-socle** (dépôt de la cellule DevOps) : discovery (Eureka), gateway, user-service, bibliothèque
  `cartati-commons`, contrats OpenAPI (`contracts/`) et environnement d'intégration commun (`infra/`).
  Ce dépôt ne contient **aucune copie** du socle.
- Le frontend est dans le dépôt commun **cartati-frontend** (réalisé en fin de projet par les 3 équipes).

## Contrats d'API (épinglés)
Les contrats vivent uniquement dans `cartati-socle/contracts/` ; ce dépôt n'en garde **aucune copie**.
La version utilisée est épinglée dans `contracts.version` (actuellement `contracts-v1.3.0`).
```bash
scripts/fetch-contracts.sh            # copie les specs du tag épinglé dans target/contracts/ (non versionné)
scripts/fetch-contracts.sh contracts-v1.1.0   # essayer une autre version avant de changer l'épinglage
```
- Source : `../cartati-socle` (ou `CARTATI_SOCLE_DIR`) ; en CI, `CARTATI_SOCLE_GIT` (URL du dépôt).
- Ce dépôt **fournit** `acquirer.yaml` et **consomme** `switch.yaml` (appels A→B) et le topic Kafka
  `payment.status` (`events.yaml`).
- Changer un contrat = Pull Request sur `cartati-socle` + nouveau tag, puis mise à jour de `contracts.version`.
- `mvn verify` (lancé à la racine) récupère lui-même les specs du tag épinglé (profil Maven `fetch-contracts`,
  `-Dcontracts.fetch.skip=true` pour s'en passer).

### Tests de contrat (`acquirer-service/src/test/java/.../contract/`)
- `AcquirerContractTest` : chaque requête et réponse de l'API (201, 202, 409, 422, 404, ProblemDetail) est validée
  contre `acquirer.yaml` (swagger-request-validator) ; après chaque test, toutes les requêtes reçues par le switch
  simulé sont validées contre `switch.yaml`.
- `SwitchStubContractTest` : chaque stub de `infra/wiremock/switch-service` est servi et sa réponse validée contre
  `switch.yaml` (un stub qui dérive du vrai switch fait échouer la CI).
- Un écart (champ renommé, type changé, statut HTTP non documenté, valeur hors enum) fait échouer le build :
  le code ne peut pas s'éloigner du contrat sans que le contrat change d'abord (PR sur cartati-socle + tag).

## CI/CD (`.github/workflows/ci.yml`)
| Job | Quand | Rôle |
|---|---|---|
| `build` | toujours | `mvn verify` : unitaires, Testcontainers, tests de contrat sur la spec épinglée |
| `contracts-pin` | toujours | si `contracts.version` change : `openapi-diff` entre l'ancien et le nouveau tag sur `acquirer.yaml` et `switch.yaml`, bloquant sans version majeure (`check-compat.sh` du socle) |
| `image` | push | `ghcr.io/<owner>/acquirer-service:<sha>` + `develop` ou `latest` (contexte `socle` = clone de cartati-socle) |
| `deploy` | push `main` | `repository_dispatch` « deploy » vers cartati-socle (`equipe-a`, tag = SHA) ; le socle déploie en SSH avec retour arrière |

Variable `SOCLE_REPOSITORY` (défaut `<owner>/cartati-socle`) ; secrets `SOCLE_READ_TOKEN`, `PACKAGES_TOKEN`
(lecture de `cartati-commons` sur GitHub Packages), `SOCLE_DISPATCH_TOKEN` (sans lui, pas de déploiement).

## Environnement local (`infra/docker-compose.local.yml`)
Lance uniquement les dépendances propres à l'équipe ; **suppose le socle démarré**
(`cd ../cartati-socle/infra && docker compose up -d` : Eureka 8761, Kafka 9092, Redis 6379, Jaeger 4318).
```bash
cp .env.example .env                      # remplir DB_PASSWORD et SPRING_DATA_REDIS_PASSWORD
cd infra && docker compose -f docker-compose.local.yml --env-file ../.env up -d --wait
cd .. && set -a && . ./.env && set +a && mvn -pl <service> spring-boot:run
```
| Conteneur | Port hôte | Rôle |
|---|---|---|
| `postgres-acquirer` | 127.0.0.1:15433 | Base de acquirer-service (`cartati_acquirer`) |
| `switch-service-stub` | 127.0.0.1:8083 | Stub WireMock du switch (équipe B), même port que le vrai service |

Le client sortant lit l'URL du switch dans `SWITCH_URL` : `http://localhost:8083` pointe sur le stub ; dans
l'environnement commun, le vrai switch-service est trouvé par Eureka.
Le stub (`infra/wiremock/switch-service/mappings/`) suit `switch.yaml` du tag épinglé : `POST /authorizations`,
`/authorizations/{id}/otp`, `/authorizations/{id}/cancel`, `GET /transactions/{id}`. Cartes de test :

| 4 derniers chiffres du PAN | Réponse du stub |
|---|---|
| `0002` | `REFUSEE` / `SOLDE_INSUFFISANT` |
| `0003` | `REFUSEE` / `CARTE_BLOQUEE` |
| `0004` | `EN_ATTENTE` / `OTP_REQUIRED` (3 essais) ; OTP `123456` → `AUTORISEE`, autre → `REFUSEE` / `OTP_INVALIDE` |
| `0005` | **réponse tardive** (12 s) : `AUTORISEE` arrive après le budget de timeout (A→B 10 s) ; le client doit couper à temps, rester `EN_ATTENTE` et ne jamais utiliser cette réponse |
| `0006` | `REFUSEE` / `PLAFOND_DEPASSE` |
| autre | `AUTORISEE`, code `A1B2C3` |


**Image Docker du service** (environnement commun, `cartati-socle/infra`) : `<service>/Dockerfile`, contexte =
racine de ce dépôt + contexte nommé `socle` pour compiler `cartati-commons` sans le copier ici
(modèle dans `cartati-socle/infra/README.md`). Activée par `COMPOSE_PROFILES=equipe-a` côté socle.

## Lancement en local
1. Démarrer le socle : `cd ../cartati-socle && mvn -q install` (publie `cartati-commons` en local), puis
   `cd infra && docker compose up -d`. Démarrer l'environnement local de l'équipe (ci-dessus).
2. `cp .env.example .env` et remplir les valeurs.
3. `mvn -q verify` puis `mvn -pl <service> spring-boot:run` : le service s'enregistre dans l'Eureka du socle
   et devient accessible via la gateway (http://localhost:8080).

## acquirer-service
- Port 8082, Swagger UI : http://localhost:8082/swagger-ui.html (bouton « Authorize » : coller un accessToken).
- Package `com.cartati.acquirer`. Base PostgreSQL `cartati_acquirer`, schéma par migrations Flyway
  (`acquirer-service/src/main/resources/db/migration`, `ddl-auto: validate`).
- Tests : `mvn -q verify` démarre un PostgreSQL **Testcontainers** (Docker requis) partagé par toute la suite
  (`PostgresIntegrationTest`) ; requêtes authentifiées par `jwt()` de spring-security-test.
- Image : `docker build -f acquirer-service/Dockerfile --build-context socle=../cartati-socle -t cartati/acquirer-service .`
- Traçage (L16, config dans cartati-commons) : chaque paiement est une trace Jaeger (http://localhost:16686),
  spans tagués `transactionId`, id propagé au switch en baggage W3C. L'appel au switch part d'un thread virtuel :
  l'exécuteur est enveloppé par `TracingExecutors.propagating` (`SwitchCallConfig`), sinon la trace serait coupée.
  Export activé par `MANAGEMENT_OTLP_TRACING_ENDPOINT` (Compose : `http://jaeger:4318/v1/traces` ; hôte :
  `http://localhost:4318/v1/traces`). Les logs portent `trace=<traceId>`.

### Commerçants
- `POST /api/acquirer/merchants` (ADMIN) : `{userId (UUID de user-service), name, country, categoryCode}` →
  201 avec `merchantId` (`M-` + 10 caractères tirés au hasard). Un utilisateur n'a qu'un commerçant
  (contrainte unique, 409 `COMMERCANT_EXISTANT`, y compris pour deux créations simultanées).
- `GET /api/acquirer/merchants/me` (MERCHANT) : le commerçant dont `userId` = claim `sub` du JWT, sinon 404
  `COMMERCANT_INCONNU`.
- Le rôle MERCHANT de l'utilisateur n'est pas vérifié à la création (pas d'appel à user-service) : il l'est
  à chaque usage, puisque toutes les routes commerçant exigent un JWT de rôle MERCHANT dont le `sub` est le
  `userId` du commerçant.

### Paiement par carte (`POST /api/acquirer/payments`, rôle MERCHANT)
- `transactionId` généré par le front, répété dans `Idempotency-Key` (obligatoire, sinon 400) et transmis
  inchangé au switch (`X-Transaction-Id`, `Idempotency-Key`). Le commerçant doit être celui du JWT (403 sinon).
- Ordre : PAN valide (Luhn, sinon 422 `CARTE_INVALIDE`) → **paiement inscrit `EN_ATTENTE` dans sa propre
  transaction, avant l'appel au switch** → appel du switch (aucune transaction de base ouverte pendant l'appel)
  → décision enregistrée avec la **réponse envoyée** (statut HTTP + corps), rejouée telle quelle aux doublons.
- Appel du switch (`SWITCH_URL`, défaut `lb://switch-service`) :
  `Bulkhead (100) ─► CircuitBreaker ─► TimeLimiter 10 s ─► RestClient (connexion 1 s, lecture 10 s)`, pas de Retry.

| Ce qui arrive | Réponse au front | Paiement |
|---|---|---|
| Décision du switch | 201 AUTORISEE / REFUSEE, ou 201 EN_ATTENTE `OTP_REQUIRED` | idem |
| Pas de réponse en 10 s, coupure, 5xx, réponse incohérente, switch lui-même sans réponse de C | 202 EN_ATTENTE `ISSUER_TIMEOUT` | EN_ATTENTE (jamais AUTORISEE) |
| Connexion refusée, aucune instance, circuit ouvert, bulkhead plein, 400/401/403/429 du switch | 201 REFUSEE `BANQUE_INDISPONIBLE`, immédiat | idem |
| 422 `BIN_INCONNU` du switch | 422 `BIN_INCONNU` | supprimé (rien n'existe nulle part) |
| Doublon pendant le premier appel | 202 état courant (EN_ATTENTE) | un seul appel au switch |
| Même `transactionId`, autre demande | 409 `IDEMPOTENCY_CONFLICT` | inchangé |

- OTP (`POST /api/acquirer/payments/{id}/otp`, MERCHANT propriétaire) : relayé au switch. Décision déjà prise :
  état courant, switch non rappelé. EN_ATTENTE sans OTP demandé : 409 `OTP_NON_ATTENDU`. Pas de réponse : EN_ATTENTE
  `ISSUER_TIMEOUT`. Switch injoignable : 503 `BANQUE_INDISPONIBLE`, l'OTP peut être ressaisi.
- Canal WALLET refusé (400) jusqu'au token-service (L15). Jamais de PAN complet, CVV ni OTP en base ou dans
  les logs (PAN masqué ; `toString()` des DTO masqués ; test `pan_cvv_and_otp_never_appear_in_the_logs`).
- Test avec le stub local : cartes `...0002` à `...0006` du tableau ci-dessus (PAN complets valides au sens de
  Luhn à choisir dans le BIN 453210, ex. `4532100000000015` autorisée).

### Statut (`GET /api/acquirer/payments/{id}`, MERCHANT propriétaire ou ADMIN)
- Paiement décidé, ou EN_ATTENTE d'OTP : renvoyé tel quel, sans appel au switch.
- EN_ATTENTE `ISSUER_TIMEOUT` : le journal du switch est relu (`GET /api/switch/transactions/{id}`, budget
  `cartati.acquirer.switch-status-timeout` = 3 s). Seule une décision explicite qui s'y trouve (AUTORISEE,
  REFUSEE, ANNULEE) change le statut ; switch muet, injoignable, 404 ou encore EN_ATTENTE : le paiement reste
  **EN_ATTENTE, jamais AUTORISEE par défaut**. Autre commerçant : 403 ; inconnu : 404 `TRANSACTION_INCONNUE`.

### Capture et annulation (L13, MERCHANT propriétaire)
- `POST /api/acquirer/payments/{id}/capture` (corps facultatif `{"amount":…}`, la totalité par défaut) :
  AUTORISEE → CAPTUREE via `POST /api/switch/captures`. 422 `MONTANT_SUPERIEUR_AUTORISE` ; déjà capturé du même
  montant : renvoyé tel quel, autre montant : 409 `IDEMPOTENCY_CONFLICT`.
- `POST /api/acquirer/payments/{id}/cancel` : AUTORISEE → ANNULEE via `POST /api/switch/authorizations/{id}/cancel`
  (reversal `MERCHANT_CANCEL`, provision libérée chez C) ; déjà ANNULEE : renvoyé tel quel.
- Autre statut : 409 `TRANSITION_INTERDITE` (contrôle local, le switch n'est pas appelé). Refus 404/409/422 du
  switch ou de l'émetteur relayés avec leur `code`. Switch ou émetteur indisponible (pas de réponse, 5xx, circuit
  ouvert) : **503 `BANQUE_INDISPONIBLE`**, le paiement reste AUTORISEE, l'opération (idempotente de bout en
  bout) peut être redemandée. Même chaîne de résilience que le paiement (Bulkhead → CircuitBreaker → 10 s).

### Remboursements (L13)
- `POST /api/acquirer/payments/{id}/refunds` (MERCHANT propriétaire, `Idempotency-Key` = `refundId` obligatoire,
  sinon 400) : `{"refundId":…,"amount":…,"reason":…}`. Paiement CAPTUREE (ou REMBOURSEE), sinon 409 ; somme ≤
  capturé selon A (422 `REMBOURSEMENT_EXCESSIF`) puis relais `POST /api/switch/refunds` : l'émetteur fait foi et
  contrôle la somme sous son verrou. Confirmation inscrite dans `refunds` (V4) et reportée sur le paiement (cumul
  de la banque, REMBOURSEE au total). 201 ; même `refundId` : réponse rejouée (`Idempotent-Replayed`), autre
  montant : 409. Panne : 503, rien d'inscrit, le même `refundId` peut être renvoyé.
- `GET /api/acquirer/payments/{id}/refunds` (MERCHANT propriétaire ou ADMIN) : du plus ancien au plus récent.

### Relevé journalier (L13)
`GET /api/acquirer/statements/daily?date=AAAA-MM-JJ[&merchantId=…]` : paiements créés pendant la journée UTC,
nombre et montant par statut (les 6, même à zéro), `refundedAmount` = remboursements effectués ce jour-là (même
sur des paiements plus anciens), `netAmount` = capturé des paiements du jour − `refundedAmount`. Sommes faites
par PostgreSQL en BIGINT (centimes). `Accept: text/csv` : export d'une ligne par paiement (`;`, PAN masqué,
pièce jointe). MERCHANT : son commerçant (`merchantId` ignoré) ; ADMIN : `merchantId` obligatoire. Date absente
ou illisible : 400 `VALIDATION_ERROR`. Tests : `StatementIntegrationTest`.

### Récupération des paiements EN_ATTENTE (L10)
Un paiement sans décision (timeout vers le switch, ou crash entre l'inscription et la décision) n'est **jamais**
AUTORISEE par défaut ; il est tranché par deux voies indépendantes :
- **Événement** `payment.status` du switch (`SwitchStatusListener`, `source: SWITCH` seulement, idempotent par
  `eventId`) : appliqué s'il fait avancer un paiement EN_ATTENTE (décision finale, ou état du switch après un
  crash) ; un événement ancien est sans effet. Cas nominal du timeout : le switch publie ANNULEE quand l'émetteur
  a acquitté le reversal.
- **Relecture du journal** (`PendingPaymentRecoveryJob`, toutes les 30 s) : paiements EN_ATTENTE sans motif ou
  `ISSUER_TIMEOUT` inchangés depuis 30 s. Décision trouvée → appliquée ; switch toujours sans décision ou
  injoignable → rien ; paiement inconnu du switch depuis 2 min → REFUSEE `BANQUE_INDISPONIBLE` (jamais transmis).
- Paiement perdu dans un crash : la décision apprise devient la réponse stockée, rejouée à un doublon du POST.
  Si l'événement arrive avant la réponse HTTP du switch, la réponse au client est celle déjà enregistrée.
- Réglages `cartati.acquirer.recovery.*` (`enabled`, `check-every`, `min-age`, `give-up-after`, `batch-size`).

### Kafka (contrat `events.yaml`)
- Consommateur idempotent (table `processed_events`) et outbox (`outbox_events`) de `cartati-commons`, migration
  V3 ; topic `payment.status` déclaré avec son `.DLT`.
- Local : Kafka du socle (`localhost:9092`) ; Compose : `SPRING_KAFKA_BOOTSTRAP_SERVERS=kafka:19092`.
- Tests : sans Kafka par défaut (consommateurs arrêtés) ; `KafkaIntegrationTest` démarre un vrai Kafka
  (Testcontainers, `apache/kafka:3.9.1`).

### JWT sans le socle complet
Le service valide les JWT de user-service (cartati-commons) en lisant son JWKS
(`CARTATI_SECURITY_JWT_JWKSETURI`, défaut `http://localhost:8080/.well-known/jwks.json` via la gateway).
La stack locale de l'équipe ne contient pas user-service :
- soit démarrer le socle (`cd ../cartati-socle/infra && docker compose up -d`) et se connecter par
  `POST http://localhost:8080/api/auth/login` ;
- soit fixer la clé publique (`CARTATI_SECURITY_JWT_PUBLICKEY`, X.509 PEM ou base64 sur une ligne) qui
  correspond à une clé privée de test, et signer soi-même ses jetons (claims `iss=cartati-user-service`,
  `aud=cartati`, `roles=[...]`).

## Conventions
- Structure de chaque service identique à `user-service` du socle :
  `config/ domain/ dto/ exception/ mapper/ repository/ security/ service/ web/`, packages `com.cartati.<service>`.
- Une fonctionnalité = un ticket Jira `CFL-<n>` = une branche `feature/CFL-<n>-<slug>` = un commit `CFL-<n> ...`.
__
