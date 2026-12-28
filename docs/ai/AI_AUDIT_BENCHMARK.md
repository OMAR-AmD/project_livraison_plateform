# Benchmark — pourquoi un Random Forest ? (document historique v1)

> ## DOCUMENT HISTORIQUE — chiffres v1, NE PAS CITER COMME ACTUELS
> Ce benchmark compare des familles de modèles sur le jeu **v1** (60 arbres, seuil 0,82, 19 novembre 2026, labels synthétiques). Il reste utile pour expliquer le **choix de famille** — Random Forest vs Isolation Forest vs règle de vitesse — à budget de faux positifs égal.
>
> **Le modèle livré est v2 (2026-12-13) :** 120 arbres, seuil **0,775**, entraînement sur routes OSRM avec split run-level sans fuite. Holdout bruité externe : **precision 0,647 / recall 0,530 / F1 0,583** ; règle de tournée : **TPR 80/98 (81,6 %), FPR 38/400 (9,5 %)** ; base rates : **8,0 %** de précision à 1 % de prévalence. Référence actuelle : **`ml/MODEL_V2.md`**.
>
> **Nommage :** le modèle détecte des **anomalies de trajectoire**, pas une
> fraude. Voir `../GLOSSARY.md`.

**Source :** `ml/supervised_vs_unsupervised.py`  
**Benchmark :** famille de modèles v1 (le modèle livré actuel est v2, `ml/train_fraud_model.py`)  
**Date :** 19 novembre 2026

> **À lire avant les chiffres :** ce benchmark est fait sur des données **synthétiques**. Il sert à choisir une **famille de modèle** à budget de faux positifs égal, pas à prouver une performance terrain. Le chiffre défendable **pour la v1** était le holdout bruité à seuil fixe 0,82 : **0,636 / 0,443**. **Pour la v2 livrée : 0,647 / 0,530 (F1 0,583)**, voir `ml/MODEL_V2.md`.

---

## 1. La question posée

Pourquoi un Random Forest plutôt que :

- une règle de vitesse simple ;
- un Isolation Forest (non supervisé) ;
- une régression logistique ?

Le simulateur fournit des labels honnête/fraude. On peut donc entraîner un modèle supervisé et comparer les quatre approches **sur les mêmes données**, avec le **même budget de faux positifs**.

---

## 2. Protocole

- Données : trajectoires synthétiques (normales + trois motifs de fraude : téléport, sprint, drift-then-vanish).
- Budget commun : **moins de 2 % de fixes honnêtes flaggés**.
- Seuil de chaque détecteur : choisi pour respecter ce budget.
- Split supervisé : 75 % entraînement / 25 % validation, `random_state=20260930`.
- Random Forest du benchmark : 200 arbres, profondeur 12, `class_weight="balanced"`.
- Modèle livré : 60 arbres, même famille et mêmes features, pour garder un artefact JSON léger.
- Évaluation : précision, rappel et taux de détection de `drift_then_vanish`.

> **Nuance importante :** `Xte` sert à la fois à fournir des lignes frauduleuses au jeu supervisé et à régler/évaluer les seuils. C’est donc un benchmark **relatif** entre détecteurs sur le même jeu, pas un test indépendant. Les chiffres sont optimistes.

---

## 2 bis. Les jeux d’entraînement et de test

Il y a **quatre protocoles différents** dans le projet. Il ne faut pas les mélanger.

| Protocole | Entraînement | Seuil | Test | Statut |
|---|---|---|---|---|
| **Modèle livré** | 400 runs honnêtes + lignes frauduleuses de `Xte` | choisi sur `Xte` (<2 % de FP) | `Xte` — **même jeu** | **0,780 / 0,896 optimiste** |
| **Benchmark RF vs autres** | `Xsup`, split 75/25 pour le fit | réglé sur `Xte` | `Xte` | **comparaison relative**, pas un test indépendant |
| **Holdout bruité** | **pas de réentraînement** (modèle livré chargé) | **0,82 fixe** | 158 runs frauduleux (4 motifs × 40) + 60 runs normaux ; 24 090 fixes | **0,636 / 0,443 : le chiffre à défendre** |
| **Règle de tournée** | tune seed 111 | 0,97 réglé sur tune | test seed 222 + 400 runs honnêtes neufs | **71/98, 29/400** |
| **Terrain** | 0 | — | 0 | **non validé** |

### Détails importants

- « **Pas de réentraînement** » signifie que le holdout bruité n’est utilisé **ni pour le fit ni pour régler le seuil**. Le modèle a déjà été entraîné sur le training set synthétique ; ici, on charge l’artefact livré et on l’évalue. C’est un **test**, pas un entraînement.
- 160 runs frauduleux ont été **tentés** (4 motifs × 40) ; 2 ont été ignorés car ils avaient moins de 4 fixes. Il reste **158 runs frauduleux valides** + **60 runs normaux** = **218 runs**, soit **24 090 fixes**.
- Les 4 motifs du holdout bruité sont : téléport, sprint, drift-then-vanish et **loop**. Le loop n’a jamais été vu à l’entraînement.
- `0,636 / 0,443` sont des métriques **broadcast** (par fix) : précision et rappel. Le F1 est **0,522**. Les chiffres run-level de la règle livrée sont **71/98** et **29/400**, mesurés séparément.

- Un **run** est une trajectoire complète ; les labels du modèle sont **par point GPS**, pas par run.
- Les métriques run-level (71/98, 29/400) agrègent les points avec `RunRule` : k=3 ou un point ≥0,97.
- `Xte` contient les trois motifs de fraude du simulateur : téléport, sprint, drift-then-vanish.
- Le modèle livré utilise une partie des lignes frauduleuses de `Xte` dans `Xsup`, puis choisit son seuil et se mesure sur `Xte` : **ce n’est pas un test indépendant**.
- Le benchmark crée un split 75/25, mais `Xval` n’est pas utilisé comme test final : le seuil et les métriques sont calculés sur `Xte`. C’est donc un **benchmark relatif entre détecteurs**, pas une estimation de généralisation.
- Le holdout bruité est le seul jeu **non utilisé** pour l’entraînement ou le seuil : routes OSRM, bruit 10 m, multipath, motif `loop` jamais vu. C’est pour ça qu’il est le chiffre défendable.
- La règle de tournée a un vrai protocole tune/test : le seuil 0,97 est réglé sur les graines 111, puis reporté sur les graines 222 et 400 runs honnêtes neufs.
- Les 0/150 runs terrain signifient qu'il n'existe **aucun vrai training/test réel** à ce jour.

---

## 2 ter. Comptes exacts du training set

Le modèle livré contient `trainingBroadcasts = **20 833**`. En rejouant `gather()` avec les mêmes seeds (`random.seed(20260930)` et `np.random.seed(20260930)` dans `train_trajectory_anomaly.py`), on retrouve exactement :

| Jeu | Runs | Fixes |
|---|---:|---:|
| Honnêtes pour l'entraînement (`Xhonest`) | 400 | **19 835** |
| Frauduleux valides (3 motifs) | 178 | **998** |
| Normaux du holdout (`Xte`) | 120 | **12 721** |
| **`Xte` total** | **298** | **13 719** |
| **`Xsup` — entraînement supervisé** | **400 honnêtes + 178 fraudes** | **20 833** |

Détail des fraudes valides :

| Motif | Runs valides |
|---|---:|
| Téléport | 60 |
| Sprint | 59 |
| Drift-then-vanish | 59 |
| **Total** | **178** |

Deux runs ont été ignorés sur les 180 tentatives : un sprint et un drift avaient trop peu de points (`<12` et `<16`).

### Ce que ça veut dire

- Le training set supervisé contient **20 833 fixes** : **19 835 honnêtes** + **998 frauduleux**, soit **4,79 % de fraudes**.
- Les **120 runs normaux de `Xte`** (12 721 fixes) ne sont **pas** dans `Xsup` : ils servent au seuil et à l'évaluation des faux positifs.
- Les **998 fixes frauduleux de `Xte`** sont, eux, utilisés dans `Xsup` **et** dans l'évaluation. C'est la fuite qui rend le 0,780/0,896 optimiste.
- Le compteur `trainingBroadcasts` du modèle livré vaut **20 833** : les comptes ci-dessus sont donc ceux de l'artefact, pas une estimation.
- **Attention à l'unité : 20 833 est un nombre de *fixes* (points GPS), pas de *runs*. Le training compte 578 runs : 400 honnêtes + 178 frauduleux.**
- À l'inverse, le holdout bruité compte **218 runs** mais **24 090 fixes** : il est plus petit en nombre de tournées, mais plus grand en nombre de points GPS que le training.

### Comment ces données sont générées

Tout est **synthétique**, par `ml/train_trajectory_anomaly.py` :

- `normal_run` : trajet honnête vers la cible, avec vitesse, arrêts, bruit GPS et coupures de signal ;
- `teleport_run` : un point aberrant loin du trajet ;
- `sprint_run` : cinq points consécutifs à 38–52 m/s ;
- `drift_then_vanish_run` : le coursier s'arrête 6–14 fixes à quelques kilomètres de la cible, puis termine ailleurs.

`build_dataset` calcule les 8 features et labellise **uniquement les fixes falsifiés**, pas toute la tournée. Aucune donnée réelle, aucun dataset public : c'est **notre simulateur**.

---

## 2 quater. Déséquilibre des classes et des prévalences

Oui, c’est déséquilibré — et il faut distinguer **fixes** et **runs**.

| Jeu | Fraudes | Honnêtes | Prévalence fraude |
|---|---:|---:|---:|
| `Xsup` — training fixes | 998 | 19 835 | **4,79 %** |
| `Xte` — holdout fixes | 998 | 12 721 | **7,27 %** |
| Holdout bruité — fixes | 1 003 | 23 087 | **4,16 %** |
| Holdout bruité — runs | 158 | 60 | **72,5 %** |
| Règle de tournée — runs | 98 | 400 | **19,7 %** |

### Ce qu’il faut comprendre

- Au niveau **fix**, le trafic honnête domine largement : c’est réaliste, et `class_weight="balanced"` compense pendant l’entraînement.
- Le holdout bruité est **enrichi en runs frauduleux** (158 fraudes / 60 honnêtes) : c’est un **stress test** pour mesurer le rappel, pas un échantillon représentatif de la prévalence réelle.
- La précision **0,636** est donc mesurée à ~4,16 % de prévalence par fix, pas à 1 %. À 1 %, la précision chute ; c’est exactement le tableau du taux de base : **9,2 %** au niveau run.
- Les 998 fixes frauduleux de `Xte` sont **les mêmes** que ceux utilisés dans `Xsup` : le déséquilibre n’est pas le seul problème, il y a aussi cette **fuite**.
- Le test de la règle de tournée (98 fraudes / 400 honnêtes, ~19,7 %) est plus proche d’un scénario de test équilibré, et c’est là que **71/98** et **29/400** sont mesurés.

**À dire :** « Oui, le training est déséquilibré, comme le trafic réel. On compense avec `class_weight`, on ne regarde pas l’accuracy, et on recalcule la précision au taux de base attendu. Le holdout bruité est volontairement enrichi en fraudes : il mesure le rappel, pas la précision terrain. »

---

## 3. Résultats

Valeurs rapportées par le benchmark, à budget de faux positifs égal :

| Détecteur | Précision | Rappel | Détection de `drift_then_vanish` |
|---|---:|---:|---:|
| Règle de vitesse (seuil réglé) | 0,585 | 0,358 | 35,8 % |
| Isolation Forest | 0,585 | 0,357 | 35,7 % |
| Régression logistique | 0,602 | 0,342 | 34,2 % |
| **Random Forest** | **0,780** | **0,896** | **89,6 %** |

### Lecture simple

- La règle de vitesse attrape surtout les téléportations/sprints ; elle rate les arrêts subtils.
- L’Isolation Forest fait **exactement** le niveau de la règle de vitesse : il ne bat pas un simple seuil.
- La régression logistique est un peu meilleure, mais reste linéaire.
- Le Random Forest gagne surtout sur `drift_then_vanish` : **89,6 %** contre **35,8 %** pour la règle.

---

## 4. Pourquoi le Random Forest gagne

### Interactions entre features

Une règle de vitesse ne voit qu’une chose : « vite = suspect ».

Le Random Forest peut apprendre des combinaisons :

- vitesse 0 **et** distance à la cible élevée **et** `stall_seconds` élevé → suspect ;
- vitesse 0 **mais** proche de la cible **et** progression normale → feu rouge, pas suspect.

C’est ce qui permet de distinguer un arrêt normal d’un `drift_then_vanish`.

### Supervisé, donc adapté aux labels disponibles

Le simulateur produit des labels. Utiliser un modèle non supervisé alors que les labels existent serait se priver d’information.

L’Isolation Forest a été **testé, mesuré, puis rejeté** : il ne battait pas une règle de vitesse et ratait le stall.

### Non linéaire

La régression logistique ne peut pas représenter facilement « arrêté **et** loin **et** sans progression ». Le Random Forest le fait sans feature engineering supplémentaire.

### Déployable

- 8 features, pas de normalisation nécessaire ;
- export JSON ;
- inférence Java en processus ;
- 60 arbres dans le modèle livré ;
- parité Java↔Python à **2,2e-16** (intégrité de l’export).

---

## 5. Ce que le benchmark ne prouve pas

- **Pas une validation terrain** : 0 run réel.
- **Pas une généralisation propre** : le seuil et certaines fraudes viennent du même jeu `Xte`.
- **Pas une performance absolue** : les 0,780/0,896 sont optimistes.
- **Pas une couverture du loop** : le benchmark ne teste pas le motif `loop` ; le holdout bruité le fait et le loop reste à **0,28 %** par point.
- **Pas une preuve que le RF est toujours meilleur** : il est meilleur **sur ce simulateur et ces motifs**.
- **Pas une calibration** : le score n’est pas une probabilité métier parfaitement étalonnée.

### Les chiffres à utiliser devant le jury

| Contexte | Chiffre | Statut |
|---|---:|---|
| Benchmark de sélection | 0,780 / 0,896 | **optimiste**, même jeu |
| Holdout bruité, seuil fixe | **0,636 / 0,443** | **le chiffre à défendre** |
| Règle livrée, runs | **71/98 / 29/400** | règle k=3 OU ≥0,97 |
| Loop, par point | **0,28 %** | angle mort assumé |

---

## 6. Reproduire

```bash
python ml/supervised_vs_unsupervised.py
```

Le script régénère les données synthétiques, entraîne les quatre détecteurs, règle chaque seuil sous le budget de 2 % et affiche le tableau.

Le modèle livré est entraîné séparément par :

```bash
python ml/train_fraud_model.py
```

---

## 7. Phrase pour le jury

> « Oui, on a benchmarké quatre approches à budget de faux positifs égal : règle de vitesse, Isolation Forest, régression logistique et Random Forest. Le Random Forest gagne surtout sur les motifs subtils comme `drift_then_vanish`, parce qu’il combine plusieurs features. L’Isolation Forest a été rejeté après mesure : il ne battait pas une règle de vitesse. Mais ces chiffres sont synthétiques et optimistes ; le chiffre défendable est le holdout bruité à 0,636/0,443, et la validation terrain reste à faire. »

---

## 8. Conclusion

Le Random Forest n’a pas été choisi parce qu’il « fait sérieux ». Il a été choisi parce que, **sur le même budget de faux positifs**, il capte mieux les interactions mouvement-distance-progression que les trois alternatives mesurées.

La limite reste la même : **les données sont synthétiques**. Le benchmark justifie le choix de la famille de modèle ; il ne remplace pas un pilote terrain.
