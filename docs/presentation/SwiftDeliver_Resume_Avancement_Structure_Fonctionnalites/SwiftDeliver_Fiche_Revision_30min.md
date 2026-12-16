# SwiftDeliver — fiche de révision 30 minutes

> Objectif : répondre juste, sans réciter le guide de 2 690 lignes.
> **Lis cette fiche dans l'ordre. Si tu n'as que 10 minutes, lis les sections 1, 3 et 5.**

---

## 1. La phrase d'ouverture (30 secondes)

> « SwiftDeliver est une plateforme de livraison du dernier kilomètre à Casablanca.
> Un client commande et paie, le backend choisit un coursier avec OR-Tools, le coursier
> livre avec un code à 6 chiffres, et chaque livraison produit une preuve HMAC chaînée.
> C'est un monolithe modulaire Spring Boot / Next.js, avec 183 tests backend et 0 échec.
> Les limites sont assumées : paiement simulé, modèle de fraude entraîné sur données
> synthétiques, et suppression du dernier scellé non détectée. »

**Pourquoi cette phrase marche :** elle dit ce que fait le produit, comment il est
construit, ce qui est prouvé, et ce qui ne l'est pas. Un coach technique entend
immédiatement que tu ne survends pas.

---

## 2. Les 8 chiffres à savoir par cœur

| # | Chiffre | Sens exact |
|---|---|---|
| 1 | **183 tests, 28 classes, 0 échec** | suite backend complète |
| 2 | **13/13** | `verify_chain.js`, vraie API + vraie base |
| 3 | **5/5** | `verify_chat_discipline.js`, aucune annulation involontaire |
| 4 | **97,9 %** | mutants couverts tués : 280 / 286 (6 survivants, 155 non couverts) |
| 5 | **5 / 20 / 15 min** | code de remise : 5 essais par livraison, 20 par coursier |
| 6 | **5 / 50 / 15 min** | login : 5 échecs par compte, 50 par IP |
| 7 | **15 MAD min + 5 MAD/km** | `max(15, ceil(km × 5))` ; 10 km = 50 MAD, pas 65 |
| 8 | **60 arbres, seuil 0,82** | Random Forest fraude ; précision 0,636 / rappel 0,443 sur holdout **synthétique** |

**Ne pas confondre :** 97,9 % n'est pas « 98 % de tout le code ». C'est 97,9 % des
mutants **couverts** par les tests ciblés.

---

## 3. L'architecture en 6 phrases

1. **Next.js** affiche ; il ne décide jamais du prix ni des droits.
2. **Spring Security** vérifie le JWT, puis la route, puis le service vérifie la
   **propriété** de la commande.
3. **Controller → Service → Repository** : aucune règle métier dans le controller.
4. **PostgreSQL** est la vérité ; **Redis** est un accélérateur (positions 30 s,
   throttle 15 min, traces de fraude 6 h).
5. **OSRM** donne les distances ; **OR-Tools** ordonne les tournées ; **Ollama** fait
   le chat ; le modèle de fraude tourne **en Java**, pas dans Ollama.
6. **SSE** pousse le badge de notifications ; les cartes, elles, **interrogent l'API
   toutes les 2 s**. Le WebSocket STOMP existe côté serveur mais n'est pas branché
   dans l'UI livrée.

---

## 4. Le parcours d'une commande (à raconter de mémoire)

1. **Login** → JWT avec `sub`, `tv`, `iat`, `exp`. `tv` permet de révoquer.
2. **Devis** → OSRM → distance + durée → facteur 1,4 en pointe → prix
   `max(15, ceil(km × 5))`.
3. **Création** → `PENDING_PAYMENT`, prix recalculé serveur, aucun coursier occupé.
4. **Paiement** → `PAID`, puis **dispatch** : tous les coursiers sont évalués,
   OR-Tools, plafond 45 min, `isServed` vérifie que la commande est réellement servie.
5. **Départ** → `IN_TRANSIT`, GPS dans Redis (30 s), publication STOMP, scoring fraude.
6. **Arrivée** → `ARRIVED` : **pas de geofence à cette étape**.
7. **Remise** → `DELIVERED` si **≤ 500 m** ou **code valide** ; HMAC v2, verrou de tête,
   `sealSeq`.
8. **Suppression** → tombstone signée si scellé ; la chaîne reste verte.
9. **Vérification** → `verifyChain` renvoie `ok`, `brokenAt`, `reason`.

**Si le coach ne retient qu'une chose :** le prix et le statut sont décidés **côté
serveur**, jamais par le navigateur.

---

## 5. Les 15 questions probables (réponses courtes)

### Q1. Pourquoi Spring Boot et pas des microservices ?

Monolithe **modulaire** : une transaction couvre plusieurs tables, pas de latence
réseau interne, un seul `docker compose up`, un seul contexte de tests. Le prix est
qu'on scale l'application entière ; à cette échelle c'est acceptable.

### Q2. Pourquoi Java 17 ?

`pom.xml` fixe `<java.version>17</java.version>` et la CI utilise JDK 17. **Pas Java 21.**

### Q3. Comment est calculé le prix ?

`PricingService` appelle OSRM, applique un facteur de congestion (1,4 entre 7–9 h et
17–19 h), puis `max(15, ceil(km × 5))`. 15 MAD est un **plancher**, pas un montant
additif. Si OSRM échoue : fallback public, puis **503** — aucune distance inventée.

### Q4. Comment le coursier est-il choisi ?

`autoDispatch` évalue **tous** les coursiers disponibles. Pour chacun : tournée
actuelle + nouvelle livraison → OR-Tools → `isServed` → temps total. Le plus court
gagne ; égalité → moins d'arrêts avant. Si aucun ne peut servir : la commande reste
`PAID` + `PENDING`, l'admin doit agir. Le dispatch ne tourne **qu'à la capture du
paiement**, pas de retry automatique.

### Q5. Pourquoi OR-Tools et pas un simple « plus proche voisin » ?

Parce qu'il faut respecter pickup avant dropoff, le même véhicule, un trajet de
45 min max, et pouvoir **abandonner** un arrêt infaisable avec une pénalité. Le
benchmark `ml/dispatch_benchmark.json` montre l'écart, mais il est **illustratif** :
scénarios simulés sur temps OSRM réels, pas une mesure terrain.

### Q6. Comment empêches-tu de deviner le code de remise ?

Code dérivé par **HMAC-SHA256** avec troncature dynamique RFC 4226, jamais stocké.
Throttle **Redis partagé** : 5 essais par livraison, 20 par coursier, fenêtre 15 min.
`INCR` + `EXPIRE` atomiques en Lua. Si Redis tombe : **fail-closed**, on refuse.
Probabilité : 5 / 1 000 000 = **0,0005 %** par livraison.

### Q7. Pourquoi un HMAC et pas un hash SHA-256 ?

Un hash est reproductible par le client et le coursier : celui qui conteste la
livraison peut recalculer le hash. Un HMAC exige une clé que seul le serveur détient.
Le payload est **canonique** : IDs, coordonnées, timestamp tronqué à la microseconde,
`prevHash` en v2.

### Q8. Comment la chaîne résiste-t-elle à deux livraisons simultanées ?

Une seule ligne `seal_chain_head` (id = 1), verrouillée par
`SELECT … FOR UPDATE`. Le second scelleur attend, lit la nouvelle tête, écrit
`prevHash = hash(A)`. Pas de fourche. `sealSeq` est incrémenté sous le même verrou.
Preuves : `SealChainWiringTest.sealingLocksTheHead` et `verify_chain.js`.

### Q9. Comment supprimer une livraison sans casser la chaîne ?

On ne supprime pas le scellé : on écrit une **tombstone** signée
(`v-tomb|deliveryId|seq|proofHash|prevHash|deletedAt|actor`) avant de supprimer la
ligne. `verifyChain` fusionne lignes vivantes et tombstones par `sealSeq`. Une
suppression SQL directe, elle, casse le successeur : c'est ce que `verify_chain`
démontre.

### Q10. Quelle est la faille connue de la chaîne ?

Supprimer le **dernier** scellé laisse une chaîne plus courte mais valide : aucun
successeur n'a de lien à casser. C'est la **faille de queue**, assumée, que l'ancre
CI de tête fermera au Sprint 1.

### Q11. Comment empêches-tu un client de lire la commande d'un autre ?

Deux niveaux : la route exige `CLIENT`, puis le service vérifie la **propriété**.
Pour la position, une commande inconnue et celle d'un autre renvoient **le même**
message « Delivery not found » : pas d'oracle d'existence. C'est une défense IDOR.

### Q12. Comment révoques-tu un JWT ?

Claim `tv` = `tokenVersion`. Au logout, `tokenVersion++`. Le filtre compare `tv` du
jeton à la version en base : un jeton volé devient inutilisable immédiatement, même
avant ses 24 h d'expiration.

### Q13. Comment l'IA peut-elle annuler une commande sans danger ?

Deux appels : `propose` (vérifie propriétaire + `PENDING`, enregistre l'intention,
**ne modifie rien**) puis `confirm` (consomme une proposition vivante de 10 min,
puis `cancelDelivery`). L'identité vient du `SecurityContext`, jamais du modèle.
Pas d'outil `delete`, pas de SQL. Le modèle 3B a déjà annulé une mauvaise commande
en test : c'est précisément pour ça que la barrière est serveur, pas dans le prompt.

### Q14. Ton modèle de fraude est-il fiable ?

Honnêtement : **non, pas encore**. 60 arbres, seuil 0,82, 8 features, exécuté en Java.
Sur holdout **synthétique** : précision 0,636, rappel 0,443. Téléportation 1,00,
sprint 0,795, dérive 0,597, **boucle 0,003 (1/354)**. C'est une validation de pipeline,
pas une performance terrain. La prochaine étape est la collecte réelle.

### Q15. Quelles sont les limites que tu assumes ?

Paiement **simulé** (aucun PSP), faille de queue, modèle synthétique, CORS `*`,
jeton SSE en query, limiteur de login **en mémoire**, WebSocket non utilisé par l'UI,
admin peut réassigner un scellé (il devient impossible à re-sceller), vérification
email non appliquée. Chacune a un correctif nommé dans le guide.

---

## 6. Les 7 pièges à ne pas dire

| ❌ Ne dis pas | ✅ Dis |
|---|---|
| « Java 21 » | **Java 17** |
| « 15 MAD + 5 MAD/km » | **15 MAD minimum**, puis 5/km : `max(15, ceil(km×5))` |
| « ARRIVED exige 500 m » | **DELIVERED** exige ≤ 500 m, ou un code valide |
| « L'UI est en WebSocket temps réel » | **Polling 2 s** pour les cartes ; SSE pour le badge ; STOMP serveur non branché |
| « 98 % de couverture » | **97,9 % des mutants couverts** (280/286) |
| « Le modèle est précis en vrai » | **Synthétique** : pipeline validé, pas terrain |
| « Le paiement est réel » | **Simulation de checkout** |

---

## 7. Si le coach attaque : « mais est-ce que c'est vrai ? »

Réponse en 20 secondes :

> « Il y a quatre niveaux de preuve. Unitaire : `SealChainTest`, `RunRuleTest`.
> Intégration : `SealChainWiringTest`, `HandoverThrottleRedisIntegrationTest`.
> Live : `verify_chain.js` 13/13 et `verify_chat_discipline.js` 5/5, sur la vraie API
> et la vraie base. CI : build, login réel, logout, rejeu du jeton refusé, rafale de
> mots de passe → 429, image qui refuse de démarrer sans clé. Ce qui n'est pas prouvé,
> je le dis : paiement simulé, modèle synthétique, faille de queue. »

**Le réflexe :** citer le **nom du test** ou le **script**, pas juste « c'est testé ».

---

## 8. Les 3 phrases de clôture

1. « C'est un **prototype avancé**, pas un produit de production. »
2. « Chaque promesse est adossée à une preuve, et chaque limite est nommée. »
3. « La prochaine étape n'est pas une fonctionnalité : c'est l'**ancre de chaîne** et
   la **collecte de données réelles**. »

---

## 9. Si on te demande « et après ? »

**Sprint 1 : 7 jours calendaires, 3 items maximum.**

- `[MUST]` **Ancre CI de tête de chaîne** : un workflow planifié enregistre le hash de
  tête ; le run suivant compare. Cela ferme la faille de suppression du dernier scellé.
- `[SHOULD]` **QR rotatifs 15 min** : un QR partagé ne reste plus valable jusqu'à la
  remise ; ancien QR rejeté, usage unique.
- `[MUST]` **Collecte terrain passive** : démarrer les runs réels pour sortir du
  synthétique et pouvoir réentraîner le modèle sur des trajectoires vraies.

**Pourquoi ces trois-là :** l'ancre ferme la faille de chaîne ; les QR réduisent la
valeur d'un code partagé ; la collecte est la seule façon de rendre le modèle de fraude
honnête. Le reste (CORS, SSE, refresh token, PSP) vient après.

---

## 10. Ton plan des 30 minutes

| Temps | À faire |
|---|---|
| 0–3 min | Lire la phrase d'ouverture et les 8 chiffres (sections 1 et 2) |
| 3–10 min | Raconter le parcours d'une commande à voix haute (section 4) |
| 10–20 min | Lire les réponses Q1–Q10, puis te les poser sans regarder |
| 20–25 min | Lire Q11–Q15 et les 7 pièges (sections 5 et 6) |
| 25–30 min | Dire les 3 phrases de clôture et la réponse « est-ce vrai ? » |

**Ne lis pas le guide de 2 690 lignes maintenant.** Garde-le ouvert comme dictionnaire :
si le coach demande un détail, cherche le nom de la classe ou du test.

---

## 11. Les 5 fichiers à pouvoir nommer

| Fichier | Ce qu'il prouve |
|---|---|
| `DeliveryService.java` | prix, dispatch, statuts, GPS, suppression |
| `DeliveryProofService.java` | HMAC, code RFC 4226, chaîne, tombstones |
| `HandoverCodeRateLimiter.java` + `RedisHandoverAttemptStore.java` | throttle fail-closed |
| `AiConfiguration.java` + `CancelProposalStore.java` | propose/confirm, pas d'annulation abusive |
| `verify_chain.js` + `verify_chat_discipline.js` | preuves live 13/13 et 5/5 |

---

*Fiche de révision. Le détail complet est dans `SwiftDeliver_Guide_Approfondi.md` ;
la synthèse est dans `SwiftDeliver_Resume_Avancement_Structure_Fonctionnalites.md`.*
