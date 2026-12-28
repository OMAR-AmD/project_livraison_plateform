# Script sécurité structuré — SwiftDeliver

> **Mise à jour 28/12/2026 — auto-hébergement.** Le blueprint Render a été retiré du dépôt ; le projet se déploie uniquement par Docker Compose (`docs/operations/DEPLOY.md`), sans dépendance cloud. Les mentions de Render ci-dessous sont historiques.

> **But :** script oral + référence, section par section.  
> **Gabarit :** Concept → Ce qui est fait → Ce qui est assumé → Prochaine étape → Phrase à dire.  
> **État :** après correctifs. CORS, CSP/HSTS, `show-sql`, rootfs read-only, `cap_drop` et `no-new-privileges` sont corrigés.  
> **Attention :** dans le PDF, les sections 1–14 sont l’état *avant* correctifs ; l’annexe est l’état *après*. Ce document est l’état **après**.

---

## 1. Architecture et surface d’attaque

**Concept —** Un monolithe est un choix de déploiement, pas une excuse pour mélanger les responsabilités. La sécurité dépend des frontières de confiance et de la surface exposée : 42 endpoints, SSE, WebSocket, chat, admin.

**Ce qui est fait —**
- Monolithe modulaire : `modules/auth`, `delivery`, `ai`, `notification`, `field`.
- Contrôleurs découpés par rôle ; services spécialisés : prix, routage, preuve, fraude, throttle.
- Nouvelle collecte terrain #5a dans `modules/field`, hors de `DeliveryService`.
- `SecurityConfig` centralise routes, rôles, JWT, CORS, headers.

**Ce qui est assumé —**
- `DeliveryService` reste un god service partiel (~1 170 lignes, 14 dépendances).
- WebSocket exposé ; admin sans MFA.
- Pas de microservices : choix assumé pour une équipe réduite et une démo.

**Prochaine étape —**
- Découper `DeliveryService` : lifecycle, dispatch, query, proof, location.
- Autoriser ou retirer le WebSocket.
- Ajouter MFA admin.

**Phrase à dire —** « Monolithe au déploiement, modulaire dans le code ; la nouvelle collecte est un module séparé, et `DeliveryService` reste le prochain chantier de découpage. »

---

## 2. Threat model — STRIDE

**Concept —** Le threat model relie les actifs, les acteurs, les frontières de confiance et les menaces. STRIDE : Spoofing, Tampering, Repudiation, Information disclosure, Denial of service, Elevation of privilege.

**Ce qui est fait —**
- Actifs : comptes, commandes, GPS, preuves, modèle de fraude, PII.
- Acteurs : anonyme, client, coursier, admin, compte compromis, lecteur de base, injecteur de prompt.
- Frontières : navigateur non fiable, GPS non fiable, serveur de confiance, base semi-fiable.
- Chaque contrôle est rattaché à une menace.

**Ce qui est assumé —**
- Pas d’atelier formel ni de pentest/red team.
- Insider, physique et supply chain partiellement hors périmètre.

**Prochaine étape —**
- Formaliser STRIDE par endpoint.
- Ajouter des abuse cases aux tests.
- Revoir le threat model à chaque évolution.

**Phrase à dire —** « Navigateur et GPS non fiables, serveur de confiance, base semi-fiable : chaque contrôle répond à une menace identifiée. »

---

## 3. Authentification

**Concept —** Prouver qui tu es : mot de passe haché, JWT signé, expiration, révocation, stockage du token, MFA, refresh, vérification email.

**Ce qui est fait —**
- BCrypt ; JWT HS256 24 h ; claim `tv` ; `tokenVersion` au logout.
- Clé ≥ 32 octets, sinon le boot échoue.
- Rôle `ADMIN` interdit à l’inscription.
- Login limité (5/compte, 50/client par 15 min), 401 générique.
- Logout révoque tous les tokens du compte.

**Ce qui est assumé —**
- Token en `localStorage` + query string pour le SSE.
- Pas de refresh token/rotation.
- Vérification email désactivée ; token imprimé dans les logs.
- Inscription `LIVREUR` libre, sans KYC.
- Login limiter en mémoire et `X-Forwarded-For` non vérifié.

**Prochaine étape —**
- Cookie `HttpOnly`/BFF ou ticket SSE courte durée.
- Supprimer le token de la query string.
- Vérification email + validation coursier.
- Login limiter Redis + proxy de confiance.
- MFA admin.

**Phrase à dire —** « Le socle JWT/BCrypt est solide ; le stockage du token et la vérification email sont les prochains correctifs. »

---

## 4. Autorisation

**Concept —** Une fois l’identité connue, décider ce que l’on peut faire : RBAC, ownership, anti-IDOR, least privilege, 401 vs 403.

**Ce qui est fait —**
- Rôles `CLIENT`, `LIVREUR`, `ADMIN` et routes séparées.
- Ownership sur commandes, annulation, suppression, notation, code de remise, notifications.
- Profil : whitelist de champs ; jamais rôle/mot de passe.
- Outils du chat : principal + ownership, jamais l’UUID du modèle.
- Tests : client2 sur client1 → 400 ; client sur admin → 403 ; token absent/modifié → 403.

**Ce qui est assumé —**
- WebSocket : `CONNECT` authentifié, `SUBSCRIBE` non autorisé.
- Inscription coursier libre ; admin sans MFA.
- IDOR renvoie 400 au lieu de 404.

**Prochaine étape —**
- Autoriser les `SUBSCRIBE` par destination ou retirer l’endpoint.
- KYC coursier ; MFA admin.
- Renvoyer 404 pour les objets inaccessibles.

**Phrase à dire —** « L’autorisation est côté serveur, pas dans l’UI ; IDOR et rôles passent, le WebSocket est le point à fermer. »

---

## 5. Secrets et configuration

**Concept —** Aucun secret par défaut, fail-fast, séparation des clés, rotation, moindre privilège.

**Ce qui est fait —**
- `RequiredSecretsGuard` refuse un `DB_PASSWORD` vide.
- `JwtService` refuse une clé < 32 octets.
- Clé de preuve dérivée : `HMAC(root, "swiftdeliver/delivery-proof/v1")`.
- Clé de code de remise distincte.
- `.env` ignoré ; CI avec placeholders ; opérateur/fournisseur d'hébergement fournit la clé JWT (aucune valeur par défaut).
- `show-sql` passé à **false**.

**Ce qui est assumé —**
- Mot de passe démo local `password123`.
- Lien de vérification email imprimé.
- `ResendEmailService` avec clé dummy par défaut et email loggé.
- `ddl-auto: update` sans migrations.
- Pas de secret manager ni rotation.

**Prochaine étape —**
- Retirer le token de vérification des logs.
- Vraie clé Resend.
- Flyway/Liquibase + `ddl-auto=validate`.
- Secret manager/rotation.
- Désactiver les comptes démo en production.

**Phrase à dire —** « Pas de secret par défaut : la plateforme refuse de démarrer sans clé ; JWT et preuve utilisent des clés séparées. »

---

## 6. Règles métier et anti-abus

**Concept —** Ne jamais faire confiance au client pour le prix, l’état, le rôle ou la position. Machine à états, rate limiting, fail-closed.

**Ce qui est fait —**
- Prix serveur : `max(15, ceil(km × 5))`.
- Machine à états `PENDING → ASSIGNED → IN_TRANSIT → ARRIVED → DELIVERED`.
- Geofence 500 m à `DELIVERED`, pas `ARRIVED`.
- Code de remise HMAC 6 chiffres, jamais stocké, constant-time.
- 5 échecs/livraison, 20/coursier par 15 min ; Redis Lua atomique ; fail-closed ; audit.
- Annulation en deux étapes, `cancelDelivery` revérifie propriété + `PENDING`.

**Ce qui est assumé —**
- GPS spoofable : le 500 m est une cohérence, pas une preuve matérielle.
- Code déterministe, sans rotation ; une photo transférée le contourne.
- Pas de rate limit général API/chat.

**Prochaine étape —**
- QR tournant (#3) et rotation du code.
- Rate limits API/chat.
- Ne pas promettre une attestation matérielle.

**Phrase à dire —** « Prix, état et code sont serveur ; le throttle Redis fail-closed est le contrôle anti-abus le plus solide. »

---

## 7. Preuve de remise et intégrité

**Concept —** Hash vs HMAC vs signature ; non-répudiation ; chaîne de scellés ; tombstone ; ancre externe.

**Ce qui est fait —**
- HMAC-SHA256 avec clé dérivée.
- Payload : delivery, courier, client, lat/lng, timestamp, `prevHash`.
- Chaîne globale : `prevHash` + `sealSeq`, tête verrouillée.
- Tombstones signés pour les suppressions légitimes.
- `verifyChain` parcourt scellés et tombstones dans l’ordre.
- Comparaison constant-time ; endpoint admin `/proof-chain`.

**Ce qui est assumé —**
- Le serveur détient la clé : un serveur compromis peut forger.
- Pas d’ancre externe ; pas de timestamp externe.
- Suppression de la queue non détectée.
- Pas de signature asymétrique.

**Prochaine étape —**
- Ancre de tête (#4), publication périodique.
- Envisager une signature asymétrique.
- Timestamp externe.
- Journal immuable.

**Phrase à dire —** « HMAC chaîné + tombstones : on détecte la modification et la suppression au milieu ; la queue et l’ancre externe sont le ticket #4. »

---

## 8. Détection de fraude

**Concept —** Decision support : le modèle signale, l’humain décide. Faux positifs, évasion, data poisoning, explicabilité.

**Ce qui est fait —**
- Random Forest 60 arbres, seuil 0,82.
- Règle k=3 fixes ≥ 0,82 ou 1 fix ≥ 0,97 ; cooldown 10 min.
- Trace Redis 6 h/120 points ; courbe et seuil dans l’admin.
- Jamais de punition automatique.
- Collecte terrain #5a : opt-in, rétention 90 jours, sources `FIELD/SIMULATED/TEST`.

**Ce qui est assumé —**
- Données synthétiques ; holdout bruité, pas terrain.
- `loop` presque aveugle (0,003).
- 0/150 runs terrain.
- Évasion possible ; artefact modèle non signé.

**Prochaine étape —**
- #5b : 150 runs réels, labellisation, réentraînement, holdout, calibration.
- Signer l’artefact modèle.
- Ajouter des features loop ; surveiller le drift ; UEBA (#7).

**Phrase à dire —** « Le modèle est un signal de revue, pas un verdict : 0/150 terrain, loop aveugle, et le plan de collecte est explicite. »

---

## 9. RAG / LLM

**Concept —** Prompt injection, confused deputy, autorisation des outils, exfiltration, hallucination. Le modèle n’est pas une frontière de sécurité.

**Ce qui est fait —**
- Ollama local ; pas d’API LLM externe.
- Chaque outil relit le principal et vérifie l’ownership.
- `proposeCancellation` vérifie propriété + `PENDING`.
- `confirmCancellation` exige une proposition vivante ; `cancelDelivery` revérifie.
- Utilise `cancelDelivery`, pas `deleteDelivery`.
- Une proposition par client ; confirmation explicite.

**Ce qui est assumé —**
- Le « oui » est médié par le modèle, pas un nonce serveur.
- Un prompt injecté pourrait appeler propose puis confirm dans le même tour.
- Pas de rate limit chat ; pas de filtre de sortie.

**Prochaine étape —**
- Nonce serveur ou confirmation UI liée à un token que le modèle ne voit pas.
- Rate limit chat.
- Garde-fous de sortie ; audit des appels d’outils.

**Phrase à dire —** « Les outils ne font pas confiance au modèle ; le point faible est que le “oui” est encore médié par le modèle, pas par un nonce serveur. »

---

## 10. Web, transport, CORS, headers

**Concept —** TLS, CORS, CSRF, XSS, CSP, HSTS, clickjacking, MIME sniffing. CORS n’est pas de l’authentification.

**Ce qui est fait —**
- Frontend/backend same-origin via proxy Next.js.
- Auth par header `Authorization: Bearer`, pas cookie.
- CSRF désactivé : cohérent avec un token stateless.
- React échappe ; pas de `dangerouslySetInnerHTML`, pas d’upload.
- **Corrigé** : CORS allowlist + `allowCredentials=false`.
- **Corrigé** : CSP, HSTS, XFO, nosniff, Referrer-Policy, Permissions-Policy.

**Ce qui est assumé —**
- CSP avec `unsafe-inline`/`unsafe-eval`.
- Token en `localStorage` et query string.
- WebSocket : origines localhost uniquement.

**Prochaine étape —**
- CSP à nonces, retirer `unsafe-eval`.
- Token hors `localStorage`/query.
- Configurer les origines WebSocket par environnement.

**Phrase à dire —** « CORS et headers sont corrigés ; le CSP est une première étape avec unsafe-inline/eval, à durcir avec des nonces. »

---

## 11. Données, logs, vie privée

**Concept —** PII, minimisation, rétention, consentement, GDPR, audit, hygiène des logs.

**Ce qui est fait —**
- Collecte terrain opt-in, consentement, rétention 90 jours, purge quotidienne.
- Coordonnées arrondies ~50 m ; sources `FIELD/SIMULATED/TEST`.
- Code de remise jamais loggé en clair.
- Lockout audit et alertes fraude.
- Tombstones signés.

**Ce qui est assumé —**
- Token de vérification imprimé.
- Email loggé par `ResendEmailService`.
- Pas de rétention pour les commandes/PII hors terrain.
- Pas d’audit immuable centralisé ; pas de chiffrement at-rest applicatif.

**Prochaine étape —**
- Retirer les tokens/emails des logs.
- Politique de rétention PII.
- Audit immuable/SIEM.
- Chiffrement at-rest ; notice de confidentialité.

**Phrase à dire —** « La collecte terrain est opt-in avec rétention 90 jours ; les logs de vérification et l’audit centralisé restent à corriger. »

---

## 12. Infra, Docker, supply chain

**Concept —** Moindre privilège conteneur, non-root, read-only, capabilities, supply chain, SCA/SAST/DAST.

**Ce qui est fait —**
- Backend/frontend non-root ; multi-stage ; healthchecks ; `npm ci` avec lockfile.
- CI : 197 tests, build frontend, images, login réel Postgres/Redis, compose, blueprint.
- Pas de secrets commités ; `.env` ignoré.
- PIT : 53/54 throttle, 92/92 preuve ; chaîne live 13/13.
- **Corrigé** : read-only rootfs, `cap_drop: ALL`, `no-new-privileges`.

**Ce qui est assumé —**
- Images/actions épinglées par tag, pas digest/SHA.
- Pas de SCA/SAST/DAST.
- Ports locaux exposés, Redis sans auth, pas de TLS local.
- Suite de tests locale non isolée (pas de Testcontainers).

**Prochaine étape —**
- Épingler les digests/SHA.
- Dependabot/Trivy, Semgrep, ZAP ; SBOM.
- DB de test/Testcontainers ; secret manager.

**Phrase à dire —** « Les conteneurs sont durcis ; la supply chain n’est pas encore outillée, c’est le prochain axe. »

---

## 13. Disponibilité et anti-DoS

**Concept —** Rate limiting, fail-closed, backpressure, dégradation gracieuse, DDoS.

**Ce qui est fait —**
- Login : 5/compte, 50/client par 15 min.
- Handover : 5/livraison, 20/coursier par 15 min ; Redis Lua ; fail-closed.
- Collecte terrain : 1 thread, file bornée, rejet best-effort.
- TTL Redis ; fallback OSRM.

**Ce qui est assumé —**
- Login limiter en mémoire, reset au restart, par instance.
- `X-Forwarded-For` non vérifié → spoof/DoS derrière IP partagée.
- Pas de rate limit général API/chat.
- Tuiles OSM / Nominatim publics = dépendances externes (repli coordonnées hors-ligne).

**Prochaine étape —**
- Login limiter Redis + proxy de confiance.
- Limite globale API/chat.
- Load test + décision VPS (#8).

**Phrase à dire —** « Le handover est fail-closed ; le login est le maillon faible, à passer sur Redis et proxy de confiance. »

---

## 14. Tests, CI et vérification

**Concept —** Unit/integration/E2E, tests négatifs, mutation testing, SCA/SAST/DAST, isolation des tests.

**Ce qui est fait —**
- 197 tests backend, 0 échec.
- Frontend build, images conteneurs, CI vert.
- PIT : 53/54 throttle, 92/92 preuve.
- Chaîne live 13/13 ; smoke tests IDOR/rôles/JWT/rate limit.
- CORS et headers corrigés ; token query confirmé.

**Ce qui est assumé —**
- Suite locale non isolée : elle a touché la base de démo (restaurée).
- Pas de SAST/DAST/SCA backend.
- Pas de fuzzing/pentest/Testcontainers.

**Prochaine étape —**
- Profil de test dédié ou Testcontainers.
- SCA/SAST/DAST dans le CI.
- Fuzzing et tests de régression sécurité.

**Phrase à dire —** « 197 tests et CI vert ; la suite locale n’est pas encore isolée, et SAST/DAST/SCA manquent. »

---

## 15. Synthèse et priorités

**Déjà solide —**
- RBAC + ownership ; IDOR/rôles testés.
- Throttle code de remise Redis Lua fail-closed.
- HMAC chaîné + tombstones.
- Secrets fail-fast et clés séparées.
- CI/tests : 197, PIT, chaîne live.

**P0 — avant tout déploiement réel :**
1. Token hors `localStorage`/query ; SSE ticket courte durée.
2. Vérification email + KYC coursier.
3. Autorisation WebSocket `SUBSCRIBE` ou suppression.
4. Login limiter Redis + proxy de confiance.
5. Flyway/Liquibase + `ddl-auto=validate`.
6. Supply chain : SCA/SAST/DAST, digests.

**P1 — durcissement :**
- Ancre de chaîne (#4).
- Nonce de confirmation LLM.
- MFA admin + refresh/rotation.
- Isolation des tests.
- Audit immuable/SIEM ; chiffrement at-rest.

**P2 — maturité :**
- CSP à nonces.
- SBOM, fuzzing, pentest.
- Zero trust réseau.

**Phrase de clôture —** « Prototype avec une architecture de confiance, des tests et des limites explicites ; le plan de durcissement est priorisé, pas caché. »

---

## Version 3 minutes

> « SwiftDeliver est un prototype. La sécurité est en profondeur : BCrypt + JWT avec révocation, RBAC + ownership, prix et états côté serveur, code de remise HMAC avec throttle Redis fail-closed, preuve HMAC chaînée avec tombstones, fraude en decision-support avec revue humaine.
>
> Les points forts : autorisation serveur, throttle du code de remise, chaîne de preuves.
>
> Les limites : token en `localStorage`/query, vérification email désactivée, WebSocket sans autorisation d’abonnement, limiteur de login en mémoire, `ddl-auto` sans migrations, 5 advisories npm dont 2 critiques.
>
> Déjà corrigé : CORS, CSP/HSTS, `show-sql`, conteneurs read-only. CI vert, 197 tests. Prochains chantiers : token storage/SSE, email/KYC, WebSocket, limiteur Redis, supply chain, ancre de chaîne. »

---

## Q&A flash

**« Pourquoi JWT ? »** Stateless, adapté au monolithe/SPA ; logout via `tokenVersion`.

**« Pourquoi localStorage ? »** Compromis prototype ; risque XSS ; prochaine étape HttpOnly/BFF ou ticket SSE.

**« Pourquoi pas de refresh ? »** Token 24 h + révocation globale ; rotation fine à venir.

**« CORS ? »** Corrigé : allowlist + credentials false ; frontend same-origin via proxy.

**« HMAC ou signature ? »** HMAC protège la base sans la clé ; signature asymétrique + ancre externe = #4.

**« GPS spoofable ? »** Oui ; 500 m = cohérence, pas preuve matérielle.

**« Redis down ? »** Handover fail-closed ; positions absentes ; collecte best-effort.

**« Base compromise ? »** HMAC empêche la forge sans clé ; chaîne détecte au milieu ; queue/serveur compromis = limites.

**« Prompt injection ? »** Outils vérifient principal/ownership ; confirmation encore médiée par le modèle.

**« Production-ready ? »** Non ; prototype avec architecture de confiance et limites explicites.

**« Priorités ? »** Token/SSE, email/KYC, WebSocket, login Redis, `ddl-auto`/Flyway, supply chain, ancre, MFA/refresh, isolation tests.

---

## Ce qu’il ne faut pas dire

- ❌ « Production-ready. »
- ❌ « Preuve infalsifiable. » → le serveur a la clé.
- ❌ « GPS prouve la position. » → spoofable.
- ❌ « Modèle validé terrain. » → synthétique, 0/150.
- ❌ « Chaîne infalsifiable. » → queue supprimable.
- ❌ « Email vérifié. » → check désactivé.
- ❌ « Admin MFA. » → pas de MFA.
- ❌ « CORS encore permissif. » → corrigé.
- ❌ « On a inventé HMAC/JWT/OSRM/RF. » → composition.
- ❌ « 15 MAD + 5/km. » → `max(15, ceil(km × 5))`.
- ❌ « Geofence à ARRIVED. » → à `DELIVERED`.

---

## Chiffres

| Élément | Valeur |
|---|---|
| Tests backend | 197/197 |
| Endpoints | 42 |
| Services Docker | 5 |
| JWT | HS256, 24 h, clé ≥ 32 octets |
| Code de remise | 6 chiffres, 5/livraison + 20/coursier par 15 min |
| Geofence | 500 m, à DELIVERED |
| Prix | `max(15, ceil(km × 5))` |
| Modèle | 60 arbres, seuil 0,82, k=3 ou ≥ 0,97 |
| Collecte terrain | 0/150 |
| PIT | 53/54 throttle, 92/92 preuve |
| Chaîne live | 13/13 |
| `DeliveryService` | ~1 170 lignes, 14 dépendances |
