# Scripts — operational helpers

Run these from the repository root unless noted. They are helpers around the
stack; the product code lives in `backend/`, `frontend/` and `ml/`.

| File | Purpose |
| :--- | :--- |
| `prepare-osrm.sh` | One-command OSRM routing-data preparation (map extract → `.osrm`) |
| `check_render_blueprint.py` · `validate_render_blueprint.py` | Validate `render.yaml` consistency / schema (CI calls `check_render_blueprint.py`) |
| `rag_regression.py` · `rag_regression_report.json` | Regression check for the RAG assistant (FAQ fast-path + open questions) |
| `demo_predict.ps1` | Call the admin prediction endpoint with a sample feature vector |
| `setup_demo_orders.js` | Create demo orders for a walkthrough |
| `field_collection_stats.sql` · `field_collection_list.sql` · `field_collection_label.sql` | Opt-in #5a field-collection queries (counts, review list, label a run) |
| `trajectory_reviews_export.sql` | Export admin review labels (`CONFIRMED`=1, `DISMISSED`=0, `ESCALATED` pending) for offline analysis / future retraining |
| `justification_securite.tex/.pdf` · `argumentaire_securite_realiste.tex/.pdf` | Written security/AI defence documents |

## Related docs

- [Field collection runbook](../docs/operations/FIELD_COLLECTION.md)
- [Deploy guide](../docs/operations/DEPLOY.md)
- [Root README](../README.md)
