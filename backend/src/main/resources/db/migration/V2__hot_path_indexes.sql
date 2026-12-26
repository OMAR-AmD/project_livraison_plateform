-- Indexes for the foreign keys and filters hit by the main read paths:
--   * deliveries by client / courier / status (dashboard lists, dispatch)
--   * notifications by recipient (bell poll)
--   * field_runs by courier (export / baseline provenance)
--   * seal_tombstone by deletion time (chain anchor / audit)
-- PostgreSQL does not index foreign keys automatically.
-- IF NOT EXISTS keeps this safe on databases that already created an index
-- manually.

CREATE INDEX IF NOT EXISTS idx_deliveries_client_id
    ON public.deliveries (client_id);

CREATE INDEX IF NOT EXISTS idx_deliveries_courier_id
    ON public.deliveries (courier_id);

CREATE INDEX IF NOT EXISTS idx_deliveries_status
    ON public.deliveries (status);

CREATE INDEX IF NOT EXISTS idx_notifications_user_id
    ON public.notifications (user_id);

CREATE INDEX IF NOT EXISTS idx_field_runs_courier_id
    ON public.field_runs (courier_id);

CREATE INDEX IF NOT EXISTS idx_seal_tombstone_deleted_at
    ON public.seal_tombstone (deleted_at);
