# SwiftDeliver — Fiche IA de soutenance (archive v1)

> ## DOCUMENT HISTORIQUE v1 — ne pas distribuer comme fiche actuelle
> Cette fiche date du **19 novembre 2026** et décrit le modèle **v1** (60 arbres, seuil 0,82). Le modèle livré est **v2** (120 arbres, seuil **0,775**, routes OSRM, split run-level sans fuite) : holdout bruité externe **precision 0,647 / recall 0,530 / F1 0,583** ; règle de tournée **TPR 81,6 % / FPR 9,5 %** ; **0/150 runs terrain**. Fiche de référence actuelle : **`ml/MODEL_V2.md`** (le PDF/TEX joints restent la version v1 historique).
>
> **Nommage :** le modèle détecte des **anomalies de trajectoire**, pas une
> fraude. « Fraude » est la conclusion d'une enquête humaine. Voir `../GLOSSARY.md`.

**Prototype académique — aide à la décision — données synthétiques — 0 run terrain**  
*19 novembre 2026*

## En 30 secondes

SwiftDeliver a **deux briques d’IA séparées** :

1. **Détecteur de fraude sur trajectoire** : un Random Forest de 60 arbres note chaque **point GPS** du coursier, puis une **règle de tournée** signale les trajets suspects à l’admin. Il **signale**, il ne condamne pas.
2. **Assistant client local** : il répond aux questions FAQ, donne des informations sur une commande précise et peut proposer/confirmer une annulation. Les 8 sujets FAQ statiques sont répondus par du **code déterministe** ; le prix est calculé par `PricingService`, pas par le LLM.

Tout est **local**, sans API LLM externe. Les données sont synthétiques : aucun run terrain à ce jour.

---

## 1. Détecteur d'anomalies de trajectoire

### Pipeline

`point GPS → 8 features → Random Forest → score 0..1 → seuil 0,82 → règle de tournée → revue admin`

Un **point GPS** (ou *fix*) est une position envoyée par le téléphone du coursier, environ toutes les 10 secondes. Le modèle ne voit pas la carte : il voit une suite de points, et chaque point est résumé en 8 nombres.

### Les 8 features

| Feature | Sens simple |
|---|---|
| `speed_mps` | vitesse entre deux points |
| `accel_mps2` | changement de vitesse |
| `dist_to_target_m` | distance restante jusqu’à la cible |
| `progress_ratio` | part du trajet déjà parcourue |
| `heading_change_deg` | changement de direction |
| `target_bearing_err` | écart entre la direction du coursier et la cible |
| `stall_seconds` | temps passé sans progresser |
| `progress_rate` | progression par seconde |

### La règle de tournée

> Une tournée est signalée si **3 points GPS consécutifs** ont un score **≥ 0,82**, **ou** si **un seul point** a un score **≥ 0,97**.

À 10 secondes d’intervalle, 3 points représentent environ 30 secondes. La clause « un seul point ≥ 0,97 » rattrape les téléportations, qui ne produisent qu’un point aberrant.

### Ce qu’il peut faire

- Détecter les téléportations, sprints et trajectoires « drift-then-vanish » sur données simulées.
- Afficher un badge **AI alert / AI ok**, une courbe de score et le seuil utilisé.
- Fournir un endpoint admin de test : `POST /api/v1/admin/fraud/predict`.
- Tourner dans le backend Java, modèle chargé une fois au démarrage.

### Ce qu’il ne peut pas faire

- Confirmer automatiquement une fraude : **l’admin décide**.
- Prouver une fraude réelle : données synthétiques, **0 run terrain**.
- Détecter correctement le **loop** : 0,28 % par point, 1/23 en tournée.
- Remplacer la revue humaine : à 1 % de prévalence, **9 alertes sur 10** sont des faux positifs.
- Être présenté comme validé terrain : c’est une **validation de pipeline**.

### Chiffres à retenir

| Métrique | Valeur |
|---|---:|
| Holdout bruité, seuil fixe : précision | **0,636** [0,582–0,689] |
| Holdout bruité, seuil fixe : rappel | **0,443** [0,373–0,517] |
| F1 | **0,522** [0,461–0,580] |
| Règle livrée : fraudes détectées | **71/98 = 72,45 %** |
| Règle livrée : tournées honnêtes signalées | **29/400 = 7,25 %** |
| Taux de base à 1 % de prévalence | précision **9,2 %** |

Détection par point sur le holdout bruité : téléport **100 %**, sprint **79,5 %**, drift **59,7 %**, loop **0,28 %**. Le 100 % du téléport est **par point** ; en tournée, la règle livrée attrape **23/25 (92 %)**.

---

## 2. Assistant client

### Deux chemins

**Chemin déterministe — 8 sujets FAQ :** retard/remboursement, chaîne du froid, colis endommagé, paiement, couverture, prix, annulation, téléphone. `FaqPolicyAnswerer` répond directement, **sans LLM**. Régression : **15/15**.

**Chemin LLM/RAG — commandes spécifiques et questions ouvertes :** retrieval pgvector + Ollama local (`llama3.2:3b`), avec outils de détails et d’annulation. L’annulation suit deux étapes (proposition puis confirmation) et vérifie la propriété et le statut `PENDING` côté serveur.

### Ce qu’il peut faire

- Répondre aux 8 sujets FAQ avec des réponses exactes.
- Expliquer le prix : `max(15 MAD, ceil(5 × km))` ; 15 MAD est un plancher ; 4 km = 20 MAD.
- Donner le statut/télémétrie d’une commande active si la position est fraîche.
- Proposer puis confirmer l’annulation d’une commande `PENDING` du client.
- Dire « I don’t know » hors FAQ, sans inventer.

### Ce qu’il ne peut pas faire

- Calculer un prix de course : le prix réel vient de `PricingService`.
- Répondre de façon fiable à n’importe quelle question ouverte : le 3B local reste faillible hors FAQ.
- Voir une commande sans commande active : le jeu de démo garde une commande active pour `client1` et une pour `client2`.
- Prendre une décision de fraude : il n’a pas accès aux scores.

Tout est local : Ollama + `nomic-embed-text` + pgvector, sans API externe. Si Ollama tombe, les 8 sujets FAQ continuent de fonctionner ; les questions de commande spécifique deviennent indisponibles.

---

## 3. Les chiffres à ne pas mélanger

| Ce qu’on mesure | Chiffre | Statut |
|---|---|---|
| Training holdout | 0,780 / 0,896 | **optimiste** : seuil choisi sur le même jeu, fraudes du jeu dans l’entraînement |
| Holdout bruité, seuil fixe | 0,636 / 0,443 | **le chiffre à défendre** |
| Règle livrée k=3 OU ≥0,97 | 71/98, 29/400 | la règle réellement utilisée |
| Diagnostic k=3 seul | 50/98, 7/400 | **pas** la règle livrée |
| Any-flag du rapport bruité | 130/158, 34/60 | baseline, **pas** la règle livrée |

La parité Java↔Python à **2,2e-16** prouve que l’export est fidèle, **pas** que le modèle est bon. Les tests backend sont **204/204**.

---

## 4. Phrase pour le jury

> « Notre IA est étroite et honnête. Le détecteur d'anomalies de trajectoire est un Random Forest de 120 arbres qui note des points GPS, applique une règle de tournée et laisse l’admin décider — il ne condamne jamais tout seul. L’assistant client est un RAG local : les huit politiques FAQ sont traitées en code pour éviter les erreurs du LLM, le LLM sert aux commandes spécifiques et aux questions ouvertes, et le prix reste calculé par le serveur. Le pipeline est testé — parité 2,2e-16 — mais il n’est pas validé terrain : 0 run réel à ce jour. C’est une aide à la décision, pas une preuve automatique. »

### À ne pas dire

- « validé sur le terrain » ;
- « 95 % de précision » ;
- « le système confirme la fraude » ;
- « le LLM calcule le prix » ;
- « les 0,780/0,896 sont une généralisation ».
