# SwiftDeliver — Bundle RAG

Ce dossier contient les fichiers utiles pour comprendre, lancer et auditer
l’assistant client de SwiftDeliver.

## Architecture en 4 couches

1. **Ingestion FAQ**
   - `faq.txt` est lu au démarrage.
   - Il est découpé, embeddé avec `nomic-embed-text` et stocké dans pgvector.
   - `ChatService.initVectorStore()` reconstruit le corpus à chaque démarrage.

2. **Fast-path déterministe**
   - `FaqPolicyAnswerer` répond aux 8 sujets FAQ fixes **sans LLM** :
     retard/remboursement, chaîne du froid, colis endommagé, paiement,
     couverture, prix, annulation, téléphone.
   - But : éviter que le petit modèle 3B invente un prix ou un délai.
   - Régression : **15/15**.

3. **LLM local + RAG + outils**
   - `ChatService` envoie au LLM local la FAQ complète, les passages récupérés
     par pgvector et les commandes actives du client.
   - Ollama : `llama3.2:3b` pour le chat, `nomic-embed-text` pour les embeddings.
   - Aucun appel à une API LLM externe.

4. **Outils et sécurité**
   - `AiConfiguration` expose :
     - `deliveryDetailsFunction` : détails + télémétrie d’une commande ;
     - `proposeCancellationFunction` / `confirmCancellationFunction` :
       annulation en deux étapes, propriété et statut `PENDING` vérifiés.
   - `ChatController` est réservé au rôle `CLIENT`.

## Fichiers

### Backend RAG

| Fichier | Rôle |
|---|---|
| `backend/src/main/java/com/delivery/backend/modules/ai/ChatController.java` | endpoint `POST /api/v1/client/chat` |
| `backend/src/main/java/com/delivery/backend/modules/ai/ChatService.java` | ingestion FAQ, retrieval, prompt, appel Ollama |
| `backend/src/main/java/com/delivery/backend/modules/ai/FaqPolicyAnswerer.java` | fast-path déterministe des 8 sujets |
| `backend/src/main/java/com/delivery/backend/modules/ai/AiConfiguration.java` | outils de détails et d’annulation |
| `backend/src/main/java/com/delivery/backend/modules/ai/CancelProposalStore.java` | état de la proposition d’annulation |
| `backend/src/main/java/com/delivery/backend/modules/ai/FraudTrailStore.java` | télémétrie lue par `deliveryDetailsFunction` |
| `backend/src/main/java/com/delivery/backend/modules/ai/RunRule.java` | règle de tournée utilisée par le badge/télémétrie |
| `backend/src/main/resources/faq.txt` | corpus FAQ officiel |
| `backend/src/main/resources/application.yml` | config Ollama, embeddings, pgvector |
| `backend/pom.xml` | dépendances Spring AI |

### Frontend

| Fichier | Rôle |
|---|---|
| `frontend/src/components/ChatWidget.js` | bulle de chat client |
| `frontend/src/lib/api.js` | appels `/api/v1/...` |

### Tests et régression

| Fichier | Rôle |
|---|---|
| `backend/src/test/java/com/delivery/backend/modules/ai/FaqPolicyAnswererTest.java` | 3 tests, 15 questions + cas commande spécifique |
| `backend/src/test/java/com/delivery/backend/modules/ai/CancelConfirmationTest.java` | règles de confirmation d’annulation |
| `scripts/rag_regression.py` | régression live des 15 questions |
| `scripts/rag_regression_report.json` | rapport 15/15 |

### Documentation

| Fichier | Rôle |
|---|---|
| `AI_AUDIT_RUNBOOK.md` | runbook d’audit, Q&A, limites |
| `AI_AUDIT_EVIDENCE.md` | preuves live de la session |
| `AI_AUDIT_ONE_PAGER.pdf` | fiche de soutenance 2 pages |
| `API_REFERENCE.md` | endpoints, dont `POST /client/chat` |
| `docker-compose.yml` | PostgreSQL/pgvector, Redis, OSRM, backend, frontend |

## Lancer

```bash
# 1. Infra + app
docker compose up -d

# 2. Ollama sur la machine hôte
ollama serve
ollama pull llama3.2:3b
ollama pull nomic-embed-text

# 3. Vérifier le backend
curl http://localhost:8080/api/v1/health
```

Le backend démarre même si Ollama est absent : le RAG complet est désactivé,
mais les 8 sujets FAQ restent disponibles via le fast-path déterministe.

## Tester le RAG

```bash
python scripts/rag_regression.py
```

Attendu : **15/15 passed**, rapport dans `scripts/rag_regression_report.json`.

Questions couvertes : prix, minimum, 4 km, navigateur, cash, paiement sécurisé,
retard 15/60 min, chaîne du froid, colis endommagé, Rabat, annulation pending,
annulation après assignation, téléphone, hors FAQ.

## Limites connues

- Le LLM local 3B reste faillible **hors des 8 sujets FAQ**.
- Il n’y a **pas de champ ETA** : ne pas lui demander « quand arrive-t-il ? » ;
  il peut confondre le prix `15 MAD` avec `15 minutes`.
- Le prix réel est calculé par `PricingService`, jamais par le LLM.
- Une annulation réelle ne doit être demandée que sur une commande `PENDING`
  jetable, pas sur les commandes de démo.
- Aucune donnée terrain : le RAG est un prototype local, pas une validation
  de production.

## Endpoint

```http
POST /api/v1/client/chat
Authorization: Bearer <client token>
Content-Type: application/json

{ "message": "What is the delivery price formula?" }
```

Réponse :

```json
{ "response": "Pricing policy: the fare is max(15 MAD, ceil(5 x road distance in km)); ..." }
```
