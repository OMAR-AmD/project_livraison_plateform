# Script oral — revue sécurité SwiftDeliver

> **Durée :** 7 minutes.  
> **Version courte :** 3 minutes, en fin de document.  
> **Q&A :** 10 questions probables, en fin de document.  
> **Important :** le PDF contient l’état *avant* correctifs dans les sections 1–14, puis un glossaire *après* correctifs. Ce script décrit l’état **après** : CORS, CSP/HSTS, `show-sql`, rootfs read-only sont corrigés.

---

## Avant de commencer

- Parle lentement. Les phrases en *italique* sont des repères, pas à lire.
- Si on t’interrompt, réponds court, puis reviens au fil.
- Ne prétends jamais que le prototype est « production-ready ».
- Les trois phrases à répéter : **« livré »**, **« partiel »**, **« limite assumée »**.

---

## 0. Ouverture — 30 secondes

Merci de prendre le temps.

Je vais vous présenter SwiftDeliver comme un **prototype**, pas comme une plateforme certifiée.

Je vais distinguer trois choses : ce qui est **livré**, ce qui est **partiel**, et ce qui est une **limite assumée**.

Le fil conducteur est simple : **la confiance ne doit pas reposer sur une seule règle**.

Nous avons construit la sécurité en profondeur, sur six couches :

1. l’identité ;
2. l’autorisation ;
3. les règles métier côté serveur ;
4. l’intégrité de la preuve ;
5. la détection de fraude ;
6. les opérations.

---

## 1. Authentification — 1 minute

Commençons par l’identité.

Les mots de passe sont hachés avec **BCrypt**.  
Un JWT **HS256** de 24 heures porte l’identité et un claim `tv`, la version de session.  
Au logout, `tokenVersion` est incrémenté : tous les tokens déjà émis deviennent invalides.  
La clé JWT fait au moins 32 octets, sinon l’application refuse de démarrer.  
Le rôle `ADMIN` ne peut pas être choisi à l’inscription.

Ce qui est **connu et assumé** :

- le token est dans `localStorage`, donc un XSS peut le voler ;
- le SSE accepte le token en query string, ce qui peut fuiter dans les logs ou le Referer ;
- il n’y a pas de refresh token ni de rotation ;
- la vérification email est désactivée, et le lien de vérification est encore imprimé dans les logs ;
- l’inscription en `LIVREUR` est libre, sans validation/KYC ;
- le limiteur de login est en mémoire et lit `X-Forwarded-For` sans vérifier le proxy.

La prochaine étape est claire : cookie `HttpOnly`/BFF ou ticket SSE courte durée, vérification email, validation des coursiers, limiteur Redis et proxy de confiance.

---

## 2. Autorisation — 1 minute

L’authentification dit **qui** vous êtes.  
L’autorisation dit **ce que vous avez le droit de faire**.

Nous avons un **RBAC** : `CLIENT`, `LIVREUR`, `ADMIN`, avec des routes séparées.  
Et surtout, nous vérifions la **propriété** de chaque objet : un client ne voit que ses commandes, un coursier que ses livraisons assignées.

Les tests le confirment :

- client2 qui tente de lire la commande de client1 → **400** ;
- client qui appelle un endpoint admin → **403** ;
- sans token ou avec un token modifié → **403**.

Le contrôle est **côté serveur**, pas dans l’interface.

Deux points restent ouverts :

- le WebSocket authentifie le `CONNECT`, mais pas les `SUBSCRIBE` ; le frontend utilise du polling, donc on peut le retirer ou ajouter une autorisation par destination ;
- l’admin n’a pas de MFA.

---

## 3. Règles métier et anti-abus — 1 minute

Ici, le principe est : **ne jamais faire confiance au client** pour le prix, l’état, le rôle ou la position.

Le prix est recalculé côté serveur : `max(15, ceil(km × 5))`.  
La machine à états refuse les transitions invalides : `PENDING → ASSIGNED → IN_TRANSIT → ARRIVED → DELIVERED`.  
Le geofence de **500 m** s’applique à `DELIVERED`, pas à `ARRIVED`.

Le code de remise est un **HMAC à 6 chiffres** :

- jamais stocké ;
- comparaison constant-time ;
- usage unique par le cycle de vie ;
- **5 échecs par livraison, 20 par coursier, par 15 minutes** ;
- compteurs Redis partagés, script Lua atomique `INCR` + `EXPIRE` ;
- **fail-closed** si Redis tombe ;
- audit de lockout et de refus.

C’est notre contrôle anti-abus le plus solide.

Ses limites :

- le GPS est **spoofable** : le 500 m est une vérification de cohérence, pas une attestation matérielle ;
- le code est déterministe, sans rotation ; une photo transférée le contourne ;
- il n’y a pas de rate limit général sur l’API ou le chat.

---

## 4. Preuve de remise et intégrité — 1 minute

Il faut distinguer trois choses :

- un **hash** est une empreinte ; il ne prouve rien contre quelqu’un qui peut recalculer ;
- un **HMAC** est un hash avec une clé secrète ; il prouve que quelqu’un qui détient la clé a signé ;
- une **signature asymétrique** utilise une clé privée et une clé publique ; elle permet une vérification externe.

Nous avons choisi **HMAC-SHA256** avec une clé dérivée pour la preuve, distincte de la clé JWT.  
Le payload contient la livraison, le coursier, le client, la position, l’horodatage et le `prevHash`.  
Chaque scellé commit sur le précédent : c’est une **chaîne**.  
Les suppressions légitimes passent par un **tombstone** signé.  
`verifyChain` parcourt les scellés et les tombstones dans l’ordre de `sealSeq`.  
La comparaison est constant-time.

Les limites, je les dis clairement :

- le serveur détient la clé : un serveur compromis peut forger ;
- il n’y a pas d’ancre externe ;
- la suppression de la **queue** de chaîne n’est pas détectée ;
- il n’y a pas de signature asymétrique.

C’est le ticket #4 : ancre de tête.

---

## 5. Fraude et LLM — 1 minute

Le modèle de fraude est un **Random Forest** de 60 arbres, seuil **0,82**.  
Une alerte part sur **3 fixes consécutifs ≥ 0,82** ou **1 fix ≥ 0,97**.  
Cooldown : 10 minutes.  
L’admin voit la courbe, le seuil, et un message explicite : **signalement, pas preuve**.  
Le système ne punit jamais automatiquement.

Ses limites :

- données **synthétiques** ;
- holdout bruité honnête, mais pas terrain ;
- motif `loop` presque aveugle ;
- **0/150** runs terrain ;
- évasion possible ; le modèle n’est pas une preuve.

Pour le RAG, le LLM est **local** avec Ollama, pas d’API externe.  
Les outils vérifient le principal et l’ownership : le modèle ne décide pas qui a le droit.  
L’annulation est en deux étapes : proposer, puis confirmer ; et `cancelDelivery` revérifie propriété + `PENDING`.

La limite : le « oui explicite » est médié par le modèle.  
Un prompt injecté pourrait appeler `propose` puis `confirm` dans le même tour.  
L’autorisation limite à ses propres commandes `PENDING`, mais ce n’est pas un nonce serveur.  
Prochaine étape : confirmation liée à un token utilisateur que le modèle ne voit pas.

---

## 6. Web, transport et infrastructure — 1 minute

Le frontend et le backend sont **same-origin** via le proxy Next.js.  
L’authentification passe par un header `Authorization: Bearer`, pas par un cookie.  
CSRF est donc désactivé, ce qui est cohérent avec ce choix.  
React échappe le texte ; il n’y a pas de `dangerouslySetInnerHTML`, ni d’upload de fichier.

Nous avons corrigé les points de configuration :

- **CORS** : allowlist d’origines, `allowCredentials=false` ;
- **CSP/HSTS/XFO/nosniff/referrer/permissions** ;
- **`show-sql`** : false ;
- conteneurs **read-only**, non-root, `cap_drop: ALL`, `no-new-privileges`.

Ce qui reste :

- `ddl-auto: update` sans migrations ;
- npm audit : 2 critiques, 3 high ;
- pas de SCA/SAST/DAST ;
- suite de tests locale non isolée de la base de démo.

---

## 7. Tests et CI — 30 secondes

Nous avons **197 tests backend**, 0 échec.  
Le frontend build, les images conteneurs et le CI sont verts.  
PIT : **53/54** mutants tués sur le throttle, **92/92** sur la preuve.  
La chaîne live est documentée à **13/13**.

Les smoke tests sécurité ont confirmé :

- IDOR, rôles, token modifié, rate limit : **OK** ;
- CORS, token query, headers : findings ;
- CORS et headers : **corrigés** ;
- token query : **reste ouvert**.

---

## 8. Conclusion — 30 secondes

Ce que je retiens :

- le socle est solide sur l’**identité**, l’**autorisation**, la **preuve** et le **throttle** ;
- les limites sont connues et documentées ;
- les prochains chantiers sont : token storage/SSE, vérification email/KYC, WebSocket, limiteur Redis, `ddl-auto`/Flyway, supply chain, ancre de chaîne, MFA/refresh, isolation des tests.

Je préfère un prototype qui dit ses limites à un prototype qui prétend être certifié.

Quelles seraient vos priorités pour la suite ?

---

## Version 3 minutes

Si tu n’as que 3 minutes, dis ceci :

> « SwiftDeliver est un prototype. La sécurité est en profondeur : BCrypt + JWT avec révocation, RBAC + ownership, prix et états côté serveur, code de remise HMAC avec throttle Redis fail-closed, preuve HMAC chaînée avec tombstones, et fraude en decision-support avec revue humaine.
>
> Les points forts sont l’autorisation serveur, le throttle du code de remise et la chaîne de preuves.
>
> Les limites sont le token en `localStorage`/query, la vérification email désactivée, le WebSocket sans autorisation d’abonnement, le limiteur de login en mémoire, `ddl-auto` sans migrations, et 5 advisories npm dont 2 critiques.
>
> Nous avons déjà corrigé CORS, CSP/HSTS, `show-sql` et le durcissement des conteneurs. Le CI est vert, 197 tests passent. Le plan de durcissement est priorisé : token storage/SSE, email/KYC, WebSocket, limiteur Redis, supply chain, ancre de chaîne. »

---

## Q&A flash

**« Pourquoi JWT ? »**  
Stateless, adapté à un monolithe et à une SPA ; le logout révoque via `tokenVersion`.

**« Pourquoi le token en localStorage ? »**  
Compromis de prototype SPA. Risque XSS ; prochaine étape cookie `HttpOnly`/BFF ou ticket SSE courte durée.

**« Pourquoi pas de refresh token ? »**  
Token de 24 h + révocation globale au logout. La rotation fine est un chantier.

**« Pourquoi CORS était permissif ? »**  
Dette de dev ; corrigé : allowlist + `allowCredentials=false`. Le frontend est same-origin via le proxy.

**« Pourquoi HMAC et pas une signature ? »**  
HMAC protège contre la modification en base sans la clé ; une signature asymétrique permettrait une vérification externe. L’ancre externe est le ticket #4.

**« Peut-on spoof le GPS ? »**  
Oui. Le 500 m est une cohérence, pas une preuve matérielle. Le code de remise et les signaux ML sont des couches complémentaires.

**« Que se passe-t-il si Redis tombe ? »**  
Le throttle du code de remise **fail-closed**. Les positions live sont absentes ; la collecte terrain est best-effort.

**« Que se passe-t-il si la base est compromise ? »**  
Le HMAC empêche de forger sans la clé ; la chaîne détecte les modifications et suppressions au milieu. La queue et un serveur compromis restent des limites.

**« Et l’injection de prompt ? »**  
Les outils vérifient le principal et l’ownership. La confirmation d’annulation est encore médiée par le modèle ; prochaine étape : nonce serveur.

**« Est-ce production-ready ? »**  
Non. C’est un prototype avec une architecture de confiance, des tests et des limites explicites.

**« Quelles sont vos priorités ? »**  
Token storage/SSE, email/KYC, WebSocket, limiteur Redis, `ddl-auto`/Flyway, supply chain, ancre de chaîne, MFA/refresh, isolation des tests.

---

## Ce qu’il ne faut pas dire

- ❌ « C’est production-ready. »
- ❌ « La preuve est infalsifiable. » → le serveur détient la clé.
- ❌ « Le GPS prouve la position. » → il est spoofable.
- ❌ « Le modèle est validé terrain. » → synthétique, 0/150.
- ❌ « La chaîne ne peut pas être falsifiée. » → queue supprimable.
- ❌ « L’email est vérifié. » → le check est désactivé.
- ❌ « L’admin a un MFA. » → pas de MFA.
- ❌ « CORS est encore permissif. » → corrigé.
- ❌ « On a inventé HMAC/JWT/OSRM/le Random Forest. » → composition, pas invention.
- ❌ « 15 MAD + 5 MAD/km. » → `max(15, ceil(km × 5))`.
- ❌ « Le geofence s’applique à ARRIVED. » → à `DELIVERED`.

---

## Chiffres à avoir en tête

| Élément | Valeur |
|---|---|
| Tests backend | **197 / 197** |
| Endpoints | **42** |
| Services Docker | **5** |
| JWT | HS256, 24 h, clé ≥ 32 octets |
| Code de remise | 6 chiffres, 5/livraison + 20/coursier par 15 min |
| Geofence | 500 m, à `DELIVERED` |
| Prix | `max(15, ceil(km × 5))` |
| Modèle | 60 arbres, seuil 0,82, k=3 ou ≥ 0,97 |
| Collecte terrain | **0/150** |
| PIT | 53/54 throttle, 92/92 preuve |
| Chaîne live | 13/13 |
| `DeliveryService` | ~1 170 lignes, 14 dépendances |
