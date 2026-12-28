# AI Audit Runbook — SwiftDeliver

> ## CHIFFRES ACTUELS — modèle v2 (2026-12-13)
> **120 arbres, seuil 0,775**, entraînement sur routes OSRM, split run-level sans
> fuite (labels synthétiques, `synthetic=true`).
>
> - Holdout bruité externe (218 runs OSRM, bruit 10 m) : **precision 0,647 / recall 0,530 / F1 0,583** (IC 95 % F1 : 0,543–0,622).
> - Règle de tournée `k=3` ou fix ≥ 0,97 : **TPR 80/98 (81,6 %)**, **FPR 38/400 (9,5 %)**.
> - Base rates (algèbre, pas terrain) : **8,0 %** de précision à 1 % de prévalence, **31,1 %** à 5 %, **68,2 %** à 20 %.
> - **0/150 runs terrain.** Référence complète : **`ml/MODEL_V2.md`** (protocole, reproduction, limites).
>
> **Ce runbook a été préparé le 18 novembre 2026 sur la v1** (60 arbres, seuil 0,82) : le détail des questions/réponses ci-dessous contient donc des chiffres v1. Pour la soutenance, utiliser le bloc v2 ci-dessus et `ml/MODEL_V2.md` ; les chiffres v1 ne servent qu'à raconter l'historique de la démarche.
>
> **Nommage :** le modèle détecte des **anomalies de trajectoire**, pas une
> fraude. Voir `../GLOSSARY.md`.

**Préparation pour :** validation technique IA/ML avec Pr. Hatim LECHGAR  
**Date de préparation (v1) :** 2026-11-18 — **mise à jour v2 :** 2026-12-28  
**Nature :** prototype académique, aide à la décision, pas un système validé terrain.

---

## 0. La règle de communication

Trois phrases à garder :

1. **Le modèle signale, l'admin décide.** Aucune fraude n'est confirmée automatiquement.
2. **Les données sont synthétiques.** Les fraudes détectées sont celles que notre simulateur a modélisées ; ce n'est pas une performance terrain.
3. **Ce qui est défendable, c'est le pipeline et l'honnêteté des mesures**, pas un score spectaculaire.

À ne jamais dire :

- « validé sur le terrain » ;
- « 95 % de précision » ;
- « le système confirme la fraude » ;
- « j'ai inventé le Random Forest / OSRM / le RAG » ;
- « le holdout d'entraînement prouve la généralisation ».

---

## 1. Ce qui tourne ce soir

| Élément | État | Preuve |
|---|---|---|
| Stack Docker | `delivery_backend`, `frontend`, `postgres`, `redis`, `osrm` up | `docker ps` |
| Backend | `UP` | `GET /api/v1/health` → `{"status":"UP","fraudModel":"loaded","fraudTrees":60}` |
| Modèle | 60 arbres, seuil **0,82**, `synthetic=true` | logs de démarrage |
| `/predict` | admin **200**, client **403**, requête incomplète **400** | tests live |
| RAG | Ollama local `llama3.2:3b` + `nomic-embed-text` | **15/15 FAQ** (fast-path déterministe) ; LLM/tools pour les commandes spécifiques |
| Tests | **204/204** suite backend (dont 4/4 `/predict`, 6/6 parité, 3/3 FAQ déterministe) | Surefire |

Commandes de contrôle :

```powershell
docker ps --format "table {{.Names}}\t{{.Status}}"
Invoke-RestMethod http://localhost:8080/api/v1/health
```

### RAG : deux chemins

- **8 sujets FAQ statiques** → `FaqPolicyAnswerer` répond en code, avant le LLM. Le script de régression passe **15/15**.
- **Commandes spécifiques / questions ouvertes** → retrieval pgvector + LLM local + outils (`deliveryDetailsFunction`, proposal/confirm de cancellation).
- **Prix** : jamais calculé par le LLM. La formule et les exemples sont déterministes ; le vrai devis reste `PricingService`.
- **Hors FAQ** : testé « Who is the CEO of SwiftDeliver? » → « I don't know », sans invention.

---

## 2. Le modèle, en une page

| Point | Valeur |
|---|---|
| Type | Random Forest supervisé, scikit-learn |
| Entraînement | offline dans `ml/train_fraud_model.py` ; le backend ne contient aucun code d'entraînement |
| Arbres | **60** |
| Profondeur | 12 |
| `min_samples_leaf` | 5 |
| `random_state` | 20260930 |
| Features | **8** features de mouvement |
| Seuil par fix | **0,82** |
| Règle de tournée | **k = 3 fixes consécutifs ≥ 0,82 OU un seul fix ≥ 0,97** |
| Artefact | `backend/src/main/resources/model/trajectory_fraud_rf.json.gz` |
| Inférence | Java, en processus, chargée une fois au démarrage |
| Démarrage | refuse de démarrer si l'artefact manque ou est illisible |
| Données | synthétiques (`synthetic=true`) ; **0 run terrain** à ce jour |

### Les 8 features

| Feature | Sens simple |
|---|---|
| `speed_mps` | vitesse du coursier en m/s |
| `accel_mps2` | accélération entre deux fixes |
| `dist_to_target_m` | distance restante jusqu'à la cible |
| `progress_ratio` | fraction du trajet déjà parcourue |
| `heading_change_deg` | changement de direction |
| `target_bearing_err` | écart entre la direction du coursier et la direction de la cible |
| `stall_seconds` | temps passé sans progresser |
| `progress_rate` | progression par seconde |

Le modèle apprend les **interactions** entre ces features : par exemple « immobile **et** encore loin de la cible » n'est pas la même chose qu'« immobile à un feu rouge ».

---

## 3. Les quatre niveaux de métriques — ne pas les mélanger

C'est le point le plus important de l'audit. Quatre protocoles différents produisent quatre séries de chiffres.

### 3.1 Holdout d'entraînement — **optimiste**

- Précision / rappel rapportés : **0,780 / 0,896** au seuil 0,82.
- **Pourquoi c'est optimiste :**
  - `Xsup = Xhonest + Xte[keep]` : l'entraînement inclut des lignes frauduleuses de `Xte` ;
  - `choose_threshold(proba, yte)` choisit 0,82 sur ce même `Xte` ;
  - les precision/recall sont ensuite calculées sur `Xte`.
- **À dire :** « Ces chiffres sont ceux du script d'entraînement, pas une généralisation. Le seuil et une partie des fraudes sont dans le même jeu. »
- **Ne pas les citer** comme performance terrain ou comme test indépendant.

### 3.2 Holdout bruité — **le chiffre à défendre**

`ml/evaluate_noisy.py` + `ml/noisy_eval_report.json` :

- routes OSRM réelles ;
- bruit GPS plus fort (sigma 10 m, multipath) ;
- motif `loop` jamais vu à l'entraînement ;
- **seuil 0,82 fixé**, aucun réentraînement.

| Métrique broadcast | Valeur | IC 95 % (cluster bootstrap par run) |
|---|---:|---:|
| Précision | **0,636** | **[0,582 – 0,689]** |
| Rappel | **0,443** | **[0,373 – 0,517]** |
| F1 | **0,522** | **[0,461 – 0,580]** |

Détection par motif (par fix) :

| Motif | Taux |
|---|---:|
| Téléport | **100 %** (40 fixes) |
| Sprint | **79,5 %** (200) |
| Drift-then-vanish | **59,7 %** (409) |
| Loop | **0,28 %** (354) — angle mort assumé |

Faux positifs sur fixes honnêtes : **254 / 23 087 = 1,10 %**.

**À dire :** « C'est le chiffre que je défends : même modèle, même seuil, autre distribution, plus de bruit, motif jamais vu. Il reste synthétique. »

### 3.3 Règle de tournée livrée — **k=3 OU ≥ 0,97**

`RunRule.java`, audité par `ml/measure_or_clause.py` :

| Métrique run-level | Valeur |
|---|---:|
| Fraudes détectées | **71/98 = 72,45 %** |
| Runs honnêtes flaggés | **29/400 = 7,25 %** |
| Téléport | 23/25 (92 %) |
| Sprint | 23/25 (92 %) |
| Drift-then-vanish | 24/25 (96 %) |
| Loop | 1/23 (4 %) |

Le seuil haut **0,97** est réglé sur les graines 111, puis reporté sur les graines 222 + 400 runs honnêtes neufs. Cette partie a un vrai protocole de séparation tune/test.

### 3.4 Diagnostics à ne pas confondre avec la règle livrée

| Script | Ce qu'il mesure | Résultat | Statut |
|---|---|---|---|
| `ml/audit_k3.py` | **k=3 seul** | 50/98 fraudes, 7/400 honnêtes | diagnostic, **pas** la règle livrée |
| `ml/noisy_eval_report.json` (`runs`) | **any-flag** | 130/158 fraudes alertées, 34/60 honnêtes non touchés | baseline, **pas** la règle livrée |
| `ml/measure_or_clause.py` | **k=3 OU ≥0,97** | 71/98, 29/400 | **règle livrée** |

Si on te demande « pourquoi 50/98 puis 71/98 ? », la réponse est : **deux règles différentes**. Le badge et l'alerte live utilisent la règle combinée ; `audit_k3.py` est un diagnostic qui isole k=3.

### 3.5 Taux de base — projection, pas mesure terrain

`ml/base_rate.py`, avec TPR = 71/98 et FPR = 29/400 :

`précision = π × TPR / (π × TPR + (1 − π) × FPR)`

| Prévalence de fraude | Précision run-level | Faux positifs par vrai positif |
|---:|---:|---:|
| 1 % | **9,2 %** | 9,91 |
| 5 % | **34,5 %** | 1,90 |
| 20 % | **71,4 %** | 0,40 |

**À dire :** « À 1 % de prévalence, environ 9 alertes sur 10 sont des faux positifs. C'est pour ça que la revue humaine est obligatoire ; le modèle n'est pas un juge automatique. »

---

## 4. Limites à annoncer avant qu'on te les demande

| Limite | Réponse courte |
|---|---|
| **Circularité** | Les fraudes sont générées par notre simulateur ; le modèle apprend en partie notre définition de la fraude. OSRM ajoute du réalisme, pas de l'indépendance. |
| **Téléport** | Détection quasi triviale (100 % any-flag) ; une règle de vitesse ferait déjà l'essentiel. Ce n'est pas l'innovation. |
| **Loop** | 0,28 % par fix, 1/23 en run : les features ponctuelles moyennent la géométrie. Piste : distance parcourue / déplacement net, revisite de zones, auto-intersections. |
| **Seuil 0,82** | Choisi sur le même `Xte` que le rapport d'entraînement, avec des fraudes de `Xte` dans l'entraînement. Les 0,780/0,896 sont optimistes. Le noisy holdout à seuil fixe (0,636/0,443) est le chiffre défendable. |
| **Parité 2,2e-16** | Preuve que l'export Java reproduit scikit-learn, pas preuve que le modèle est bon. C'est de l'intégrité numérique. |
| **0 run terrain** | 0/150 runs réels ; le pilote terrain est une étape suivante, pas un résultat acquis. |
| **Calibration** | Le score n'est pas calibré (pas d'isotonic/Platt) ; 0,82 est un seuil de décision, pas une probabilité métier parfaitement étalonnée. |
| **RAG** | 8 sujets FAQ répondus par `FaqPolicyAnswerer` déterministe (**15/15**) ; le LLM/RAG reste pour les commandes spécifiques et les questions ouvertes. Une réponse FAQ fausse avait été trouvée et corrigée ; le LLM 3B reste faillible hors FAQ. |

---

## 5. Q&A — réponses courtes

**« Quel modèle ? »**  
Random Forest supervisé, 60 arbres, 8 features, scikit-learn offline, export JSON, inférence Java en processus.

**« Quelles données d'entraînement ? »**  
Un simulateur de trajets : honnêtes, téléport, sprint, drift-then-vanish. Le holdout bruité ajoute un motif `loop` jamais vu. Aucune donnée terrain.

**« Pourquoi un Random Forest ? »**  
Données tabulaires, interactions non linéaires, interprétabilité et export léger. L'Isolation Forest a été construit et rejeté : il ne battait pas une règle de vitesse et ratait le stall.

**« Pourquoi 60 arbres ? »**  
Compromis taille/rappel ; 120, 60 et 40 ont été comparés, 60 retenu pour le meilleur rappel dans une taille d'artefact raisonnable.

**« Pourquoi le seuil 0,82 ? »**  
Honnêtement : choisi sur le même `Xte` que le rapport d'entraînement pour garder les faux positifs honnêtes sous 2 %. Donc les 0,780/0,896 sont optimistes. Le noisy holdout avec seuil fixe donne 0,636/0,443, et c'est ce que je défends. Un split train/validation/test propre est la prochaine étape.

**« Pourquoi la précision chute entre 0,780 et 0,636 ? »**  
Autre distribution : routes OSRM, bruit 10 m, multipath, motif `loop` inconnu, seuil fixe. C'est attendu, et c'est plus honnête que de citer le holdout d'entraînement.

**« Le modèle est-il validé terrain ? »**  
Non. 0 run réel. C'est un prototype de pipeline, pas un système validé.

**« La parité 2,2e-16 prouve quoi ? »**  
Que le Java livré et scikit-learn donnent la même probabilité à 1e-16 près. C'est une preuve d'intégrité de l'export, pas de qualité du modèle.

**« Pourquoi le loop est-il si faible ? »**  
Les features sont ponctuelles : un virage en cercle peut ressembler à une progression normale sur un fix. Il faut des features géométriques de trajectoire. C'est un problème de données et de représentation, pas une hyperparamètre à tourner.

**« Le téléport à 100 %, c'est impressionnant ? »**  
Non, c'est presque une règle de vitesse. Le modèle est utile pour les motifs subtils ; la revue humaine reste indispensable.

**« Et à 1 % de prévalence ? »**  
La précision run-level tombe à 9,2 % : environ 9 alertes sur 10 sont des faux positifs. À 20 %, elle monte à 71,4 %. D'où la revue humaine et le coût du faux positif.

**« Comment est calculé le prix ? »**  
Par `PricingService`, code déterministe : `max(15 MAD, ceil(5 × distance_km))`. Les questions de prix passent par le fast-path FAQ déterministe ; le LLM ne calcule pas le prix, il n'est utilisé que pour les commandes spécifiques et les questions ouvertes.

**« Le RAG hallucine ? »**  
Risque réel hors FAQ. Les 8 sujets FAQ sont répondus par le fast-path déterministe (**15/15**). Le LLM/RAG reste pour les commandes spécifiques et les questions ouvertes ; testé « Who is the CEO? » → « I don't know ». Le 3B reste faillible sur l'ouvert, et on ne prétend pas le contraire.

**« Pourquoi pas un LLM externe ? »**  
Tout est local : Ollama + embeddings + pgvector. Pas de clé API, pas de dépendance cloud pour l'audit.

---

## 6. Séquence live recommandée (10–15 min)

### Étape 1 — santé (30 s)

```powershell
Invoke-RestMethod http://localhost:8080/api/v1/health
```

Attendu :

```json
{"status":"UP","fraudModel":"loaded","fraudTrees":60}
```

### Étape 2 — inférence directe `/predict` (2 min)

Endpoint admin, nouveau ce soir : `POST /api/v1/admin/fraud/predict`.

Corps : les 8 features. Résultats testés avec l'artefact livré :

| Vecteur | Score | Seuil | `fraud` |
|---|---:|---:|---|
| Conduite normale | 0,0308 | 0,82 | `false` |
| Sprint / téléport | 0,9893 | 0,82 | `true` |
| Colis stationnaire loin cible | 0,9142 | 0,82 | `true` |

Sécurité testée : admin **200**, client **403**, requête incomplète **400**.

**Message :** « Le endpoint renvoie un score par fix, pas un verdict de tournée. La règle k=3/0,97 est au-dessus. »

### Étape 3 — RAG (2 min)

Question client :

```text
What is the delivery price formula?
```

Réponse attendue : `max(15 MAD, ceil(5 × distance in km))`, 15 MAD est un plancher, pas un « base + 5 » ; un trajet de 4 km coûte 20 MAD.

Le fast-path FAQ déterministe répond aux 8 sujets statiques ; le script `python scripts/rag_regression.py` passe **15/15** (`scripts/rag_regression_report.json`). Le LLM/RAG reste pour les commandes spécifiques.

Pour une question de commande spécifique, `client1` a une commande active `DEMO-CLIENT1-NORMAL` (`IN_TRANSIT`). Après le live drive, elle contient les points de télémétrie. Le test unitaire vérifie qu'une question contenant un UUID n'est **pas** interceptée par le fast-path.

**Message :** « Les 8 sujets FAQ sont répondus en code pour éviter les erreurs du 3B ; le LLM/RAG sert aux commandes spécifiques. Le prix est calculé par `PricingService`, pas par le LLM. »

### Étape 4 — preuve run-level (3 min, si demandé)

Montrer les rapports déjà générés, sans relancer les 500 runs :

- `ml/noisy_eval_report.json` : 0,636 / 0,443 / 0,522 ; 1,10 % de faux positifs sur fixes honnêtes.
- `ml/bootstrap_ci_report.json` : IC 95 %.
- `ml/base_rate_report.json` : 9,2 % / 34,5 % / 71,4 %.

Si on demande la règle livrée en live, `python ml/measure_or_clause.py` prend quelques minutes ; mieux vaut l'avoir déjà exécuté et montrer la sortie.

### Étape 5 — interface admin (optionnel, 1–2 min)

Pour montrer **comment** la détection se fait, ne commence pas par la ligne déjà alertée.

**Avant l'audit** : `node scripts/setup_demo_orders.js --prepare` → deux commandes propres, aucun badge AI.

**Pendant l'audit** : `node scripts/setup_demo_orders.js --drive` (~60 s). Le script envoie les points un par un, affiche les scores, et le badge `DEMO-CLIENT2-FRAUD` passe **AI alert** après **3 points frauduleux consécutifs**. Rafraîchis `/dashboard/deliveries` pendant l'exécution.

Ne relance pas `verify_fraud_panel.js` : il ajouterait 3 lignes `PANEL-*` et brouillerait le jeu à deux commandes.

### Étape 6 — limites (1 min)

Annoncer soi-même : synthétique, 0 terrain, loop faible, seuil 0,82 optimiste, parité = intégrité.

---

## 7. Fallback si le live casse

| Problème | Plan B |
|---|---|
| Backend down | `docker compose up -d backend` ; vérifier `/health` ; logs `docker logs delivery_backend --tail 80` |
| `/predict` indisponible | Montrer les tests Surefire 4/4 + les sorties sauvegardées de ce runbook |
| Ollama lent | Poser une question FAQ courte ; sinon montrer la réponse corrigée et expliquer que le prix reste du code |
| Frontend down | Rester sur les endpoints API et les rapports JSON |
| OSRM down | Le noisy holdout a déjà été exécuté ; montrer `ml/noisy_eval_report.json` |
| Question imprévue | Revenir à la règle : « prototype synthétique, décision-support, chiffre défendable = noisy holdout » |

**Ne pas** réentraîner, ne pas changer le seuil, ne pas modifier le modèle pendant l'audit.

---

## 8. Fichiers de preuve

| Fichier | Rôle |
|---|---|
| `backend/src/main/resources/model/trajectory_fraud_rf.json.gz` | modèle livré, 60 arbres, seuil 0,82 |
| `backend/.../ai/TrajectoryFraudModel.java` | inférence Java |
| `backend/.../ai/TrajectoryFraudService.java` | scoring live par fix |
| `backend/.../ai/RunRule.java` | règle k=3 OU ≥0,97 |
| `backend/.../ai/FraudTrailStore.java` | trace Redis + badge |
| `backend/.../ai/FraudPredictionController.java` | endpoint `/predict` |
| `ml/noisy_eval_report.json` | métriques noisy holdout |
| `ml/bootstrap_ci_report.json` | IC 95 % par cluster bootstrap |
| `ml/base_rate_report.json` | projection 1/5/20 % |
| `ml/measure_or_clause.py` | audit de la règle livrée |
| `ml/audit_k3.py` | diagnostic k=3 seul |
| `ml/requirements.txt` | environnement épinglé |
| `ml/README.md` | commandes et limites |
| `backend/.../ai/FaqPolicyAnswerer.java` | fast-path FAQ déterministe (8 sujets) |
| `backend/.../ai/FaqPolicyAnswererTest.java` | 3 tests, 15 questions + cas commande spécifique |
| `scripts/rag_regression.py` | régression live 15 questions |
| `scripts/rag_regression_report.json` | 15/15, réponses enregistrées |
| `scripts/setup_demo_orders.js` | reset contrôlé : client1 normale + client2 frauduleuse |
| `AI_AUDIT_EVIDENCE.md` | sorties réelles de ce soir, fallback si le live casse |
| `AI_AUDIT_ONE_PAGER.pdf` | fiche de soutenance **2 pages A4** (version imprimable) |
| `AI_AUDIT_ONE_PAGER.md` / `.tex` | sources Markdown et LaTeX de la fiche |
| `AI_AUDIT_BENCHMARK.md` | benchmark RF vs règle de vitesse, Isolation Forest, régression logistique |

---

## 9. Après l'audit (pas ce soir)

1. **Split propre** : train / validation / test au niveau run ; seuil choisi sur validation, métriques sur test.
2. **20–30 runs réels** sur téléphones de l'équipe : vrai bruit GPS, quelques fraudes jouées.
3. **Features géométriques** pour le loop : distance parcourue / déplacement net, revisite de zones, auto-intersections.
4. **Calibration** du score (Platt/isotonic) puis seuil par coût métier.
5. **Pilote terrain** et labels issus des décisions admin.
6. **RAG** : la régression 15/15 est déjà en place ; l'étendre aux questions de commande spécifique et aux questions ouvertes adversariales, ajouter des citations de source, et éventuellement tester `llama3.1:8b` pour l'ouvert.
7. **Structure `ml/`** en `data/services/core/tests/models`, sans casser la parité.

---

## 10. État Git / discipline

- Sprint 1 : #1/#2 non modifiés.
- Fix carte `0eec2c1` : **local seulement**, non pushé.
- Nouveaux fichiers `/predict`, `faq.txt`, scripts ML : **non pushés**.
- Aucun réentraînement du modèle ce soir.
- La fiche est un document de préparation, pas une preuve de validation terrain.
