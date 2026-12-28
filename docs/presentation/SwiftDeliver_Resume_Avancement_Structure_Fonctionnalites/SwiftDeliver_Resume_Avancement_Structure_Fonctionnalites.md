# SwiftDeliver — avancement, structure et fonctionnalités

> **Mise à jour 28/12/2026 — auto-hébergement.** Le blueprint Render a été retiré du dépôt ; le projet se déploie uniquement par Docker Compose (`docs/operations/DEPLOY.md`), sans dépendance à un fournisseur cloud. Les mentions de Render dans ce document (daté d'octobre 2026) sont historiques ; pour l'état courant, voir le README et `docs/jury/`.

> Plateforme de livraison du dernier kilomètre (Casablanca) — Next.js + Spring Boot.
> Document de synthèse : où en est le projet, comment il est organisé, ce que fait
> chaque fonctionnalité, et le parcours complet d'une donnée de l'entrée à la sortie.
>
> **Version approfondie :** chaque point est développé (problème → décision →
> implémentation → cas limites → preuves → limites) dans
> [`SwiftDeliver_Guide_Approfondi.md`](SwiftDeliver_Guide_Approfondi.md).

**Dernière mise à jour :** 21 octobre 2026
**Dépôt :** `project_livraison_plateform` (branche `main`)
**État :** fonctionnel, durci, testé — prêt pour la démonstration.

---

## 1. Où en est le projet ?

Le cœur du produit est terminé et vérifié : un client commande et paie, un coursier
livre avec suivi GPS, un administrateur supervise, et chaque livraison produit une
**preuve cryptographique vérifiable**. Les points de durcissement identifiés après la
v4 (compteurs partagés, chaîne de scellés, secrets, annulation assistée) sont livrés.

| Domaine | État | Preuve |
|---|---|---|
| Authentification, rôles, révocation | Terminé | JWT + `tokenVersion`, tests `JwtServiceTest`, `LoginRateLimiterTest` |
| Devis et tarification | Terminé | `PricingServiceTest` (4), fallback OSRM |
| Commande, paiement simulé, machine à états | Terminé | `DeliveryService` + tests de transition |
| Dispatch automatique et optimisation de tournée | Terminé | DVRP-TW à la capture + OR-Tools VRP |
| Suivi GPS | Terminé | API interrogée toutes les 2 s par les cartes ; STOMP publié côté serveur, SSE pour le badge |
| Code de remise 6 chiffres + QR | Terminé | Throttle Redis partagé, fail-closed, audit |
| Preuve HMAC + chaîne de scellés | Terminé | `SealChainTest` (13), `SealChainWiringTest` (26), `verify_chain.js` 13/13 |
| Détection de fraude GPS (ML) | Terminé | Random Forest en Java, `TrajectoryFraudModelTest` |
| Assistant IA (RAG) + outils | Terminé | `llama3.2:3b` + pgvector, annulation en 2 temps |
| Notifications | Terminé | SSE + persistance |
| Interfaces client / coursier / admin | Terminé | Next.js 14, PWA, cartes, modales |
| Tests backend | Terminé | **183 tests, 0 échec, 28 classes** |
| Démos live | Terminé | `verify_chain` 13/13, `verify_chat_discipline` 5/5 |

### Les chiffres à retenir (toujours les mêmes)

- **183 tests backend**, 0 échec, 28 classes.
- **PIT 97,9 % des mutants couverts tués** (280 / 286 : 280 tués, 6 survivants,
  155 non couverts) sur le périmètre throttle + preuves + chaîne. Ce n'est pas 98 %
  de tout le code.
- **`verify_chain.js` : 13/13** — scellés, concurrence, tombstone, suppression SQL.
- **`verify_chat_discipline.js` : 5/5** — aucune mutation involontaire.
- Empreinte mesurée : **~1,4 Go de RAM** au total, démarrage complet **~4 min**
  (dont OSRM).

---

## 2. Stack technique

| Couche | Technologie | Rôle |
|---|---|---|
| Frontend | Next.js 14.2 (App Router), React 18, Tailwind 3.4 | Interfaces client, coursier, admin ; PWA |
| Cartes | Leaflet 1.9 + tuiles OpenStreetMap | Suivi live, sélection d'adresses, tournées |
| Backend | Spring Boot 3.4.1, Java 17 | API REST, règles métier, sécurité |
| Temps réel | SSE (badge) + STOMP côté serveur ; cartes en polling 2 s | Notifications, positions GPS |
| Base de données | PostgreSQL 15 + pgvector | Données métier + vecteurs FAQ |
| Cache / compteurs | Redis 7 | Throttle du code, limite de connexion, trails |
| Routage | OSRM (local, secours public) | Distances et durées réelles |
| Optimisation | OR-Tools (VRP) | Ordre des arrêts d'une tournée |
| IA locale | Ollama `llama3.2:3b` + `nomic-embed-text` | Chat RAG, sans API externe |
| ML fraude | Scikit-learn hors ligne → JSON, scoring en Java | Score de trajectoire |
| Déploiement | Docker Compose, Render | Local et cloud |
| CI | GitHub Actions | Build, tests, smoke tests |

---

## 3. Structure du projet

```text
plateforme-livraison-feature-ui-fixes-and-revenue-logic/
│
├── backend/                              API et logique métier (Spring Boot)
│   ├── src/main/java/com/delivery/backend/
│   │   ├── BackendApplication.java        point d'entrée
│   │   ├── config/
│   │   │   ├── SecurityConfig.java        règles d'accès par rôle
│   │   │   ├── JwtAuthenticationFilter.java  lit et valide le jeton
│   │   │   ├── WebSocketConfig.java       STOMP + auth (non utilisé par l'UI)
│   │   │   ├── RedisConfig.java           sérialisation Redis
│   │   │   ├── RequiredSecretsGuard.java  refuse de démarrer sans secret
│   │   │   └── DemoDataSeeder.java        comptes de démonstration
│   │   └── modules/
│   │       ├── auth/                      comptes, rôles, connexion, limites
│   │       ├── delivery/                  commandes, prix, dispatch, suivi,
│   │       │                              preuves, chaîne de scellés, throttle
│   │       ├── ai/                        fraude ML, chat RAG, annulation
│   │       └── notification/              notifications + flux SSE
│   ├── src/main/resources/application.yml configuration (secrets par env)
│   └── src/test/java/…                    28 classes de tests (183 tests)
│
├── frontend/                             Interface (Next.js 14)
│   ├── src/app/                          pages : login, register, dashboard
│   │   └── dashboard/                    deliveries, notifications, profile
│   ├── src/components/                   cartes, modales, chat, stats, fraude
│   ├── src/context/AuthContext.js        session et rôle côté client
│   ├── src/lib/api.js                    appels API centralisés
│   ├── public/                           manifest PWA, icônes, service worker
│   └── verify_*.js                       scripts de démonstration live
│
├── ml/                                   entraînement du modèle de fraude
├── osrm-data/                            données de routage Casablanca
├── scripts/                              utilitaires d'exploitation
├── docker-compose.yml                    Postgres, Redis, OSRM, backend
├── render.yaml                           déploiement Render
├── init.sql                              extensions (pgvector)
└── *.md                                  documentation du projet
```

### Comment lire le code (ordre conseillé)

1. `config/SecurityConfig.java` — qui peut appeler quoi.
2. `modules/delivery/DeliveryService.java` — le cœur : création, paiement,
   dispatch, statuts, scellement.
3. `modules/delivery/DeliveryProofService.java` — HMAC et vérification de chaîne.
4. `modules/ai/ChatService.java` — prompt, outils, garde-fous.
5. `frontend/src/app/dashboard/deliveries/` — les trois vues (client, coursier,
   admin) dans un seul point d'entrée.

---

## 4. Les fonctionnalités, une par une

### 4.1 Inscription, connexion et rôles

**Ce que voit l'utilisateur.** Un formulaire d'inscription (client ou coursier) et de
connexion. Une fois connecté, il arrive sur le tableau de bord correspondant à son
rôle : `CLIENT`, `LIVREUR` (coursier) ou `ADMIN`.

**Comment ça marche.** Le mot de passe est haché (BCrypt). À la connexion, le backend
signe un JWT qui contient l'identifiant, le rôle et un numéro de version
(`tokenVersion`). Chaque requête passe par `JwtAuthenticationFilter`, qui vérifie la
signature et la version. À la déconnexion, la version est incrémentée : tous les
jetons précédents deviennent invalides immédiatement.

**Garde-fous.** Limite de tentatives de connexion par fenêtre glissante
(`LoginRateLimiter`), réponse `429` avec `Retry-After`. Les routes sont protégées par
rôle dans `SecurityConfig`.

**Fichiers.** `modules/auth/AuthService.java`, `JwtService.java`,
`LoginRateLimiter.java`, `config/JwtAuthenticationFilter.java`.

---

### 4.2 Devis et tarification

**Ce que voit l'utilisateur.** Il saisit une adresse de départ et une adresse
d'arrivée ; il reçoit un prix, une distance et une durée **avant** de commander.

**Comment ça marche.** `PricingService` interroge OSRM pour obtenir la distance et la
durée routières réelles, puis applique la grille : **15 MAD minimum, puis 5 MAD/km**
(`max(15, ceil(km × 5))` — ce n'est pas un montant additif : 10 km = 50 MAD, pas 65),
avec un plafond de durée de trajet de 45 minutes. Si l'OSRM configuré ne répond pas,
le service tente le serveur public de démonstration, et journalise quel moteur a
répondu. Si les deux échouent, la réservation échoue honnêtement : **aucune distance
n'est inventée**.

**Pourquoi c'est important.** Un prix faux dès le départ fausse la confiance, la
comptabilité et les litiges. Le fallback évite qu'une panne de cartographie bloque
toutes les réservations.

**Fichiers.** `modules/delivery/PricingService.java`, `application.yml`
(`application.osrm.base-url`, `fallback-url`).

---

### 4.3 Création de commande et paiement

**Ce que voit l'utilisateur.** Il décrit son colis, choisit les adresses, valide : la
commande est créée en attente de paiement (`PENDING_PAYMENT`). Le paiement est une
**simulation de checkout** (aucun prestataire réel n'est branché) ; à la capture, la
commande passe à `PAID` et entre dans le circuit de dispatch.

**Comment ça marche.** `createDelivery` enregistre la commande avec le prix du devis.
`capturePayment` vérifie que l'appelant est bien le client et que la commande attend
un paiement, puis passe le statut de paiement à `PAID`. **Le dispatch ne démarre
qu'après la capture** : une commande non payée n'occupe pas de capacité coursier.

**Statuts de paiement.** `PENDING_PAYMENT`, `PAID`, `REFUNDED` (après annulation d'un
paiement capturé), `VOIDED` (annulation avant capture). Seul `PAID` compte dans le
chiffre d'affaires.

**Fichiers.** `modules/delivery/DeliveryService.java` (`createDelivery`,
`capturePayment`), `PaymentStatus.java`.

---

### 4.4 Dispatch automatique

**Ce que voit l'utilisateur.** Après paiement, la commande reçoit un coursier sans
intervention manuelle. L'admin peut ensuite changer ce choix.

**Comment ça marche.** Un heuristique **DVRP-TW** (véhicules multiples, fenêtres de
temps) évalue **tous** les coursiers disponibles : il ne retient que ceux dont la
tournée existante + ce nouvel arrêt tiennent dans la fenêtre de 45 minutes, puis
choisit celui dont la tournée résultante est la plus courte. Auparavant, le premier
coursier qui « rentrait » absorbait toutes les commandes ; le scoring équilibre la
flotte. S'il n'y a aucun coursier, la commande reste `PENDING` et l'admin est
prévenu par les écrans de supervision.

**Fichiers.** `DeliveryService.autoDispatch`, `RouteOptimizationService` (OR-Tools
pour l'ordre des arrêts d'une tournée existante).

---

### 4.5 Optimisation de tournée (OR-Tools)

**Ce que voit le coursier.** Un bouton « optimiser ma tournée » qui réordonne ses
arrêts et affiche l'itinéraire sur une carte.

**Comment ça marche.** `RouteOptimizationService` construit un problème VRP avec les
arrêts du coursier (coordonnées utilisables uniquement) et les temps de trajet OSRM,
puis renvoie l'ordre optimal et le trajet. Les arrêts sans coordonnées sont ignorés
proprement au lieu de faire échouer toute la tournée.

**Fichiers.** `modules/delivery/RouteOptimizationService.java`,
`RouteOptimizationResponse.java`, `frontend/src/components/OptimizedRouteModal.js`.

---

### 4.6 Suivi GPS (quasi temps réel, polling 2 s)

**Ce que voient le client et l'admin.** Une carte avec la position du coursier, mise à
jour en continu, et le statut de la commande.

**Comment ça marche.** Le coursier envoie sa position (`PATCH /{id}/location`). Le
backend vérifie qu'il est bien affecté et que la commande est `IN_TRANSIT`, met à jour
Redis (TTL 30 s), puis publie sur un canal STOMP. **Dans l'UI livrée, le client et
l'admin n'utilisent pas ce canal : les cartes interrogent l'API toutes les 2 s**
(`ClientLiveMap`, `AdminMap`). Le STOMP est une capacité serveur prête mais non
branchée ; le SSE, lui, sert au badge de notifications. Une interception WebSocket
vérifie le JWT à la connexion.

**Fichiers.** `DeliveryService.updateCourierLocation`,
`config/WebSocketConfig.java`, `config/WebSocketAuthInterceptor.java`,
`frontend/src/components/TrackingMap.js`, `AdminMap.js`, `ClientLiveMap.js`.

---

### 4.7 Machine à états des livraisons

**Ce que voit l'utilisateur.** Un statut clair, qui ne saute jamais une étape :
`PENDING → ASSIGNED → IN_TRANSIT → ARRIVED → DELIVERED`, ou `CANCELLED`.

**Comment ça marche.** Le service refuse les transitions impossibles (par exemple
`ARRIVED` sans être passé par `IN_TRANSIT`) et les actions d'un coursier qui n'est pas
affecté. Le passage à `ARRIVED` ne vérifie que le statut courant ; c'est le passage à
**`DELIVERED`** qui exige d'être à **500 m maximum** du point de livraison, **ou** un
code de remise valide. Le passage à `DELIVERED` scelle la preuve (voir 4.9).

**Pourquoi c'est important.** C'est la colonne vertébrale du produit : sans machine à
états stricte, les statistiques, les preuves et les litiges n'ont aucun sens.

**Fichiers.** `DeliveryService.updateDeliveryStatus`, `DeliveryStatus.java`.

---

### 4.8 Code de remise à 6 chiffres (et QR)

**Ce que voient le client et le coursier.** Le client affiche un code à 6 chiffres
(ou un QR) ; le coursier le saisit ou le scanne à la remise. Un mauvais code est
refusé, et trop de mauvais codes bloquent temporairement les essais.

**Comment ça marche.** Le code est **dérivé par HMAC** de l'identifiant de la commande
et d'une clé dédiée : il est donc vérifiable sans stocker le code en clair. Le
throttle est **partagé via Redis** : une seule écriture atomique
(`INCR` + `EXPIRE` en Lua) garantit que deux instances backend partagent le même
budget. Limites : **5 échecs par livraison** et **20 par coursier** sur 15 minutes ;
réponse `429` avec `Retry-After` ; un succès remet le compteur à zéro. En cas de panne
Redis, la tentative est **refusée** (fail-closed), jamais contournée. Chaque blocage
est journalisé (`HANDOVER_LOCKOUT_AUDIT`).

**Cycle de vie du code.** Un code n'est émis que pour une commande ouverte ; il devient
inutilisable une fois la commande `DELIVERED` ou `CANCELLED` — la remise est donc
**single-use par construction**.

**Fichiers.** `DeliveryProofService.handoverCode` / `verifyHandoverCode`,
`HandoverCodeRateLimiter.java`, `RedisHandoverAttemptStore.java`,
`HandoverLockoutAudit.java`, `frontend/src/components/HandoverCodeModal.js`,
`ScanHandoverModal.js`.

---

### 4.9 Preuve de livraison HMAC

**Ce que voit l'admin.** Pour chaque livraison terminée : une empreinte, l'heure, les
coordonnées, la distance, et un verdict « authentique / falsifiée ».

**Comment ça marche.** Au moment de la remise, le backend construit une charge utile
canonique (identifiants, coordonnées, horodatage arrondi à la microseconde, distance,
code vérifié) et calcule un **HMAC-SHA256** avec une clé dérivée du secret de preuve.
La même charge utile est recalculée plus tard : si elle correspond, la preuve est
intacte ; sinon, elle a été modifiée. La signature couvre aussi le **prevHash** (voir
4.10), ce qui empêche de déplacer un scellé valide sur une autre livraison.

**Fichiers.** `modules/delivery/DeliveryProofService.java`,
`backend/src/test/java/.../DeliveryProofServiceTest.java`.

---

### 4.10 Chaîne de scellés et `verifyChain`

**Ce que voit l'admin.** Un bouton « vérifier la chaîne » qui répond `ok: true` avec le
nombre de scellés et de suppressions enregistrées, ou qui nomme la **première rupture**.

**Comment ça marche.** Chaque scellé contient le hash du précédent (`prevHash`) dans
son payload v2 : modifier un ancien scellé casse tous les suivants. Une séquence
monotone (`seal_seq`) et un verrou sur la tête de chaîne (`SELECT … FOR UPDATE`)
sérialisent les scellés concurrents : deux livraisons terminées en même temps
forment **une seule ligne**, jamais une fourche. Les suppressions légitimes passent
par des **tombstones signées**, ce qui garde la chaîne verte tout en gardant une trace.
Un backfill au démarrage relie les scellés antérieurs sans les réécrire.

**Limite assumée.** Supprimer le **dernier** scellé laisse une chaîne valide : c'est
exactement ce que l'ancre de tête (roadmap) fermera.

**Fichiers.** `SealChainHead.java`, `SealTombstone.java`, `SealChainBackfill.java`,
`DeliveryService.verifySealChain`, `frontend/verify_chain.js`.

---

### 4.11 Détection de fraude sur trajectoire (ML)

**Ce que voit l'admin.** Un badge de score sur les livraisons suspectes, une courbe de
score, et une explication des signaux. **Aucune punition automatique** : un humain
décide.

**Comment ça marche.** Un Random Forest, entraîné hors ligne (`ml/`) puis exporté en
JSON, est exécuté **dans le processus Java** à chaque point GPS. Il combine des
signaux simples (vitesse, progression vers la destination, arrêts suspects, sauts)
pour produire un score. Les alertes sont limitées dans le temps (cooldown de 10 min)
pour ne pas inonder l'admin. Le modèle est explicitement marqué **synthétique** tant
qu'il n'y a pas d'historique réel : les scores ne sont pas une précision terrain.

**Fichiers.** `modules/ai/TrajectoryFraudService.java`,
`TrajectoryFraudModel.java`, `FraudTrailStore.java`,
`frontend/src/components/FraudTag.js`, `FraudTrailModal.js`, `ml/`.

---

### 4.12 Assistant IA (RAG) et annulation en deux temps

**Ce que voit le client.** Un chat qui répond sur la FAQ et sur **ses** commandes
(statut, prix, distance), et qui peut **proposer** une annulation.

**Comment ça marche.** `ChatService` indexe la FAQ dans pgvector (`nomic-embed-text`)
et interroge Ollama (`llama3.2:3b` par défaut, 8B optionnel). Le modèle ne reçoit que
trois outils : détails d'une commande, **proposer** une annulation, **confirmer** une
annulation.

**La règle des deux temps.** Une annulation exige deux appels : `propose` enregistre
l'intention **sans rien modifier**, `confirm` n'exécute qu'une proposition vivante et
concordante (10 minutes, une par client). Une confirmation sans proposition, ou sur
une autre commande, est refusée sans mutation. L'implémentation est en mémoire :
perdre une proposition coûte une question, jamais une annulation abusive.

**Pourquoi c'est ainsi.** En test live, le modèle 3B a réellement annulé une commande
non demandée sur un « annule-la » ambigu. Depuis, la barrière est **côté serveur**, pas
dans la prose du modèle. Le modèle ne boucle pas toujours la confirmation lui-même
(pas de mémoire de sa propre proposition) : d'où la recommandation d'un bouton
« Confirmer » côté interface, que le backend supporte déjà.

**Fichiers.** `modules/ai/ChatService.java`, `CancelProposalStore.java`,
`AiConfiguration.java`, `frontend/src/components/ChatWidget.js`,
`frontend/verify_chat_discipline.js`.

---

### 4.13 Notifications

**Ce que voit l'utilisateur.** Une cloche avec un compteur, et des messages lors des
changements d'état (affectation, arrivée, livraison, annulation).

**Comment ça marche.** Les notifications sont persistées en base, puis poussées en
temps réel via **SSE** (`/notifications/stream`). Un endpoint donne le compteur de non
lues, un autre permet de tout marquer comme lu.

**Fichiers.** `modules/notification/NotificationService.java`,
`NotificationController.java`, `frontend/src/app/dashboard/notifications/`.

---

### 4.14 Tableaux de bord et statistiques

**Ce que voit chaque rôle.**

- **Client** : ses commandes, le suivi, le code de remise, la notation.
- **Coursier** : ses livraisons actives, l'optimisation de tournée, ses statistiques
  (livraisons terminées, note moyenne), le scan de remise.
- **Admin** : toutes les livraisons, l'affectation, les preuves, l'état de la chaîne,
  les alertes de fraude, le chiffre d'affaires (**uniquement les paiements `PAID`**).

**Détail important.** Une commande `ARRIVED` compte comme **en cours**, pas comme
terminée, dans les statistiques coursier et admin : sinon le chiffre d'affaires et les
performances seraient gonflés.

**Fichiers.** `DeliveryService.getCourierStats` / `getAdminStats`,
`frontend/src/components/CourierStats.js`, `AdminView.js`.

---

### 4.15 Notes et évaluations

**Ce que voit le client.** Après livraison, il note le coursier (étoiles) et peut
laisser un commentaire.

**Comment ça marche.** La note n'est acceptée que pour une commande `DELIVERED`
appartenant au client, une seule fois. Elle alimente la note moyenne du coursier.

**Fichiers.** `DeliveryService.rateDelivery`, `RatingModal.js`, `StarRating.js`.

---

### 4.16 PWA et mode hors ligne

**Ce que voit l'utilisateur.** L'application s'installe sur téléphone et affiche une
page hors ligne propre au lieu d'une erreur du navigateur.

**Comment ça marche.** Un manifest et un service worker mettent en cache la coquille
de l'application ; la page `/offline` sert de repli. Les actions qui exigent le réseau
restent bloquées proprement, sans faire croire à un succès.

**Fichiers.** `frontend/public/`, `ServiceWorkerRegister.js`, `app/offline/`.

---

## 5. Le cycle de la donnée, de l'entrée à la sortie

Le schéma `SwiftDeliver_Cycle_Donnees_Entree_Vers_Sortie.png` (dans ce dossier)
montre les trois colonnes : **ENTRÉE → TRAITEMENT → SORTIE**, avec le stockage en bas.
Voici le détail pas à pas.

### Étape 1 — Authentification
- **Entrée :** email + mot de passe.
- **Traitement :** vérification BCrypt, limite de tentatives, signature JWT avec rôle
  et `tokenVersion`.
- **Sortie :** jeton utilisable par le frontend ; rôle qui décide de l'écran affiché.

### Étape 2 — Devis
- **Entrée :** adresse de départ, adresse d'arrivée.
- **Traitement :** OSRM (puis secours public) → distance et durée ; grille tarifaire.
- **Sortie :** prix ferme, distance, durée. Rien n'est enregistré à ce stade.

### Étape 3 — Commande et paiement
- **Entrée :** colis, adresses, mode de paiement.
- **Traitement :** création `PENDING_PAYMENT`, puis capture simulée → `PAID` →
  déclenchement du dispatch.
- **Sortie :** commande persistée, prête à être affectée.

### Étape 4 — Dispatch
- **Entrée :** position et charge des coursiers, commande payée.
- **Traitement :** DVRP-TW (fenêtre 45 min) → meilleur coursier ; OR-Tools pour
  l'ordre des arrêts.
- **Sortie :** commande `ASSIGNED`, tournée du coursier mise à jour.

### Étape 5 — Suivi GPS
- **Entrée :** positions GPS du coursier (toutes les ~10 s).
- **Traitement :** contrôle `IN_TRANSIT` + affectation, mise à jour Redis, scoring
  Random Forest sur la trajectoire.
- **Sortie :** carte live pour le client et l'admin ; alerte fraude éventuelle pour
  revue humaine.

### Étape 6 — Arrivée
- **Entrée :** déclaration du coursier.
- **Traitement :** contrôle `IN_TRANSIT` (pas de geofence à cette étape), transition
  `ARRIVED`. La proximité (≤ 500 m) est contrôlée à la remise, pas ici.
- **Sortie :** statut mis à jour, notification au client.

### Étape 7 — Remise
- **Entrée :** code à 6 chiffres saisi ou QR scanné.
- **Traitement :** throttle Redis (5 / livraison, 20 / coursier / 15 min), vérification
  HMAC du code.
- **Sortie :** `DELIVERED` + preuve scellée, ou refus `429` sans changement d'état.

### Étape 8 — Preuve et chaîne
- **Entrée :** identifiants, GPS, horodatage canonique, code vérifié, `prevHash`.
- **Traitement :** HMAC-SHA256 du payload v2, mise à jour de la tête de chaîne sous
  verrou.
- **Sortie :** preuve vérifiable, chaîne consultable via `/proof-chain`, verdict
  `verifyChain` nommant la première rupture s'il y en a une.

### Étape 9 — Assistant IA
- **Entrée :** question libre du client.
- **Traitement :** RAG sur la FAQ (pgvector) + outils métier (détails, proposer,
  confirmer).
- **Sortie :** réponse contextualisée ; une annulation ne s'exécute qu'après
  proposition **et** confirmation.

### Où la donnée est stockée

| Donnée | Emplacement | Durée de vie |
|---|---|---|
| Comptes, commandes, notifications | PostgreSQL | Persistante |
| Scellés, tête de chaîne, tombstones | PostgreSQL | Persistante (preuve) |
| FAQ vectorisée | PostgreSQL + pgvector | Rechargée au démarrage |
| Compteurs de throttle, trails | Redis | TTL (15 min pour le throttle) |
| Positions live | Redis (30 s), lues par polling 2 s ; STOMP publié côté serveur | Courte, pour l'affichage |
| Propositions d'annulation | Mémoire du backend | 10 min, une par client |

---

## 6. Sécurité en profondeur

1. **Secrets obligatoires.** `JWT_SECRET_KEY` et `DB_PASSWORD` n'ont **aucune valeur
   par défaut** : le backend refuse de démarrer en nommant la variable manquante
   (`RequiredSecretsGuard`). Un test vérifie qu'aucune configuration commitée ne
   contient le mot de passe de démonstration.
2. **Mots de passe.** BCrypt, jamais renvoyés ni journalisés.
3. **Sessions.** JWT signé, révocation par `tokenVersion` à la déconnexion.
4. **Autorisation.** Chaque route vérifie le rôle ; chaque action vérifie en plus la
   propriété de la ressource (un client ne peut pas annuler la commande d'un autre).
5. **Anti-bruteforce.** Limite de connexion + throttle du code de remise, tous deux
   avec `429` et `Retry-After` ; le throttle est **fail-closed**.
6. **Intégrité.** HMAC-SHA256 par livraison, chaîne de scellés, tombstones signées,
   scellés terminaux (impossible de re-sceler ou de désassigner une commande scellée).
7. **Traçabilité.** Journal d'audit des blocages (`HANDOVER_LOCKOUT_AUDIT`), historique
   des statuts, notifications.
8. **Comptes de démonstration.** Créés et re-synchronisés à chaque démarrage à partir
   de `DEMO_PASSWORD` (généré par Render en production). Ils sont **démo uniquement**
   et ne doivent jamais être utilisés pour des données réelles.

---

## 7. Comment vérifier soi-même

```powershell
# 1) Suite backend (183 tests)
cd backend
.\mvnw.cmd test

# 2) Démonstration live de la chaîne (backend + base démarrés)
cd ..\frontend
node verify_chain.js          # attendu : 13/13

# 3) Discipline des outils du chat (Ollama + backend)
node verify_chat_discipline.js  # attendu : 5/5
```

Les scripts de démonstration utilisent la vraie API et la vraie base : ils ne simulent
pas les réponses.

---

## 8. Limites connues (et assumées)

| Limite | Impact | Statut |
|---|---|---|
| Suppression du **dernier** scellé non détectée | La chaîne reste valide | Fermée par l'ancre de tête (roadmap) |
| Le modèle 3B ne boucle pas toujours la confirmation | L'annulation n'aboutit pas, mais rien n'est cassé | Bouton « Confirmer » côté UI recommandé |
| Propositions d'annulation en mémoire | Perdues au redémarrage / non partagées entre instances | Acceptable : coût = reposer la question |
| Modèle de fraude entraîné sur données synthétiques | Scores non représentatifs du terrain | Collection de données réelles à lancer |
| Paiement simulé | Pas de transaction réelle | Hors périmètre de la démo |
| OSRM public en secours | Dépendance externe, quotas | Documenté ; OSRM local en priorité |
| PostgreSQL Render gratuit | Expire le **2 novembre 2026** | Faire un `pg_dump` avant |
| Chat sans mémoire de conversation | Le modèle oublie sa proposition | Barrière côté serveur + UI |

---

## 9. Ce qui reste (roadmap)

**Sprint 1 — 7 jours calendaires (3 éléments maximum) :**

1. **`[MUST]` Ancre CI de la tête de chaîne** — un workflow planifié lit
   `/proof-chain` et commite le hash de tête. *Preuve de sortie :* supprimer le
   dernier scellé → le run suivant voit une tête différente de l'ancre.
2. **`[SHOULD]` QR rotatifs** — codes expirant après 15 minutes, codes déjà utilisés
   refusés. *Preuve de sortie :* ancien QR rejeté, QR réutilisé rejeté, QR frais
   scellé.
3. **`[MUST]` Démarrer la collecte terrain passive** — pipeline actif, premiers runs
   étiquetés vers l'objectif de 150. *Preuve de sortie :* pipeline en marche + N runs
   enregistrés.

**Sprint 2 et après :** retrain v2 du modèle, UEBA par coursier, test de charge +
décision VPS, vidéo finale. La collecte de données commence au sprint 1 car chaque
semaine perdue ne se rattrape pas.

---

## 10. Lancer le projet en local

```powershell
# 1) Préparer les secrets (obligatoires)
copy .env.example .env
# éditer .env : JWT_SECRET_KEY (openssl rand -hex 32) et DB_PASSWORD

# 2) Démarrer l'infrastructure + backend
docker compose up -d

# 3) Démarrer le frontend
cd frontend
npm install
npm run dev
```

| Service | URL |
|---|---|
| Frontend | http://localhost:3000 |
| API backend | http://localhost:8080/api/v1 |
| OSRM | http://localhost:5000 |
| Ollama | http://localhost:11434 |

**Comptes de démonstration** (mot de passe = `DEMO_PASSWORD` ; en local, la valeur par
défaut documentée est `password123`) : `client1@swift.com`, `courier1@swift.com`,
`admin@swift.com`. **Démo uniquement** — ne pas réutiliser ces comptes en production.

---

## En résumé

SwiftDeliver n'est plus une maquette : c'est une chaîne complète et vérifiable.
Le client entre une adresse, le système calcule un prix réel, affecte un coursier,
suit le trajet, exige une preuve de remise, et scelle cette preuve dans une chaîne
infalsifiable. Les points fragiles ont été traités un par un, avec des tests et des
démonstrations live — et les limites restantes sont écrites noir sur blanc plutôt que
cachées.
