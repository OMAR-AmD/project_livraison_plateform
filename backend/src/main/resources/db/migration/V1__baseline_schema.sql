-- SwiftDeliver baseline schema (PostgreSQL 15 + pgvector).
--
-- This captures the schema that Hibernate `ddl-auto: update` had produced
-- before Flyway owned migrations. On an existing database without
-- flyway_schema_history, `spring.flyway.baseline-on-migrate=true` records a
-- baseline at version 1 and skips this file (then V2+ apply normally).
-- On a fresh/empty database this file runs first, followed by V2+.

CREATE EXTENSION IF NOT EXISTS vector;

-- ---------------------------------------------------------------------------
-- users
-- ---------------------------------------------------------------------------
CREATE TABLE public.users (
    id uuid NOT NULL,
    avatar_url character varying(255),
    created_at timestamp(6) without time zone,
    default_address character varying(255),
    email character varying(255) NOT NULL,
    email_verified boolean DEFAULT false,
    first_name character varying(255),
    last_name character varying(255),
    password character varying(255) NOT NULL,
    phone_number character varying(255),
    role character varying(255) NOT NULL,
    token_expires_at timestamp(6) without time zone,
    updated_at timestamp(6) without time zone,
    verification_token character varying(255),
    token_version bigint,
    field_data_consent boolean DEFAULT false,
    CONSTRAINT users_pkey PRIMARY KEY (id),
    CONSTRAINT uk6dotkott2kjsp8vw4d0m25fb7 UNIQUE (email),
    CONSTRAINT users_role_check CHECK (((role)::text = ANY ((ARRAY['ADMIN'::character varying, 'LIVREUR'::character varying, 'CLIENT'::character varying])::text[])))
);

-- ---------------------------------------------------------------------------
-- deliveries
-- ---------------------------------------------------------------------------
CREATE TABLE public.deliveries (
    id uuid NOT NULL,
    created_at timestamp(6) without time zone,
    description character varying(255) NOT NULL,
    dropoff_address character varying(255) NOT NULL,
    dropoff_lat double precision,
    dropoff_lng double precision,
    payment_status character varying(255),
    pickup_address character varying(255) NOT NULL,
    pickup_lat double precision,
    pickup_lng double precision,
    price double precision,
    rating integer,
    review_comment character varying(1000),
    status character varying(255) NOT NULL,
    updated_at timestamp(6) without time zone,
    client_id uuid NOT NULL,
    courier_id uuid,
    delivered_at timestamp(6) without time zone,
    delivered_lat double precision,
    delivered_lng double precision,
    proof_distance_m double precision,
    proof_hash character varying(64),
    code_verified boolean,
    code_verified_at timestamp(6) without time zone,
    prev_hash character varying(64),
    seal_seq bigint,
    CONSTRAINT deliveries_pkey PRIMARY KEY (id),
    CONSTRAINT deliveries_status_check CHECK (((status)::text = ANY ((ARRAY['PENDING'::character varying, 'ASSIGNED'::character varying, 'IN_TRANSIT'::character varying, 'ARRIVED'::character varying, 'DELIVERED'::character varying, 'CANCELLED'::character varying])::text[]))),
    CONSTRAINT fkj6yevaabd2vjav4ujbeg0dfb6 FOREIGN KEY (client_id) REFERENCES public.users(id),
    CONSTRAINT fkqji5t8v33hktbswhyr7o2hw6t FOREIGN KEY (courier_id) REFERENCES public.users(id)
);

-- ---------------------------------------------------------------------------
-- notifications
-- ---------------------------------------------------------------------------
CREATE TABLE public.notifications (
    id uuid NOT NULL,
    created_at timestamp(6) without time zone,
    is_read boolean DEFAULT false NOT NULL,
    message character varying(255) NOT NULL,
    user_id uuid NOT NULL,
    CONSTRAINT notifications_pkey PRIMARY KEY (id),
    CONSTRAINT fk9y21adhxn0ayjhfocscqox7bh FOREIGN KEY (user_id) REFERENCES public.users(id)
);

-- ---------------------------------------------------------------------------
-- Field-data collection (consented, real runs only)
-- ---------------------------------------------------------------------------
CREATE TABLE public.field_runs (
    id uuid NOT NULL,
    consent_version character varying(32),
    courier_id uuid NOT NULL,
    delivery_id uuid NOT NULL,
    label character varying(32),
    label_source character varying(64),
    labeled_at timestamp(6) without time zone,
    labeled_by uuid,
    last_fix_at timestamp(6) without time zone,
    point_count integer NOT NULL,
    retention_until timestamp(6) without time zone NOT NULL,
    source character varying(16) NOT NULL,
    started_at timestamp(6) without time zone NOT NULL,
    CONSTRAINT field_runs_pkey PRIMARY KEY (id),
    CONSTRAINT uk_field_runs_delivery UNIQUE (delivery_id),
    CONSTRAINT field_runs_label_check CHECK (((label)::text = ANY ((ARRAY['HONEST'::character varying, 'TELEPORT'::character varying, 'SPRINT'::character varying, 'DRIFT_THEN_VANISH'::character varying, 'LOOP'::character varying, 'EXCLUDE'::character varying])::text[]))),
    CONSTRAINT field_runs_source_check CHECK (((source)::text = ANY ((ARRAY['FIELD'::character varying, 'SIMULATED'::character varying, 'TEST'::character varying])::text[])))
);

CREATE TABLE public.field_trace_points (
    id uuid NOT NULL,
    accel_mps2 double precision NOT NULL,
    dist_to_target_m double precision NOT NULL,
    fraud boolean NOT NULL,
    heading_change_deg double precision NOT NULL,
    lat double precision NOT NULL,
    lng double precision NOT NULL,
    model_version character varying(64),
    progress_rate double precision NOT NULL,
    progress_ratio double precision NOT NULL,
    recorded_at timestamp(6) without time zone NOT NULL,
    run_flagged boolean NOT NULL,
    score double precision NOT NULL,
    speed_mps double precision NOT NULL,
    stall_seconds double precision NOT NULL,
    target_bearing_err double precision NOT NULL,
    threshold double precision NOT NULL,
    run_id uuid NOT NULL,
    CONSTRAINT field_trace_points_pkey PRIMARY KEY (id),
    CONSTRAINT fk6onl2r1mwon1owjbpsddafuke FOREIGN KEY (run_id) REFERENCES public.field_runs(id)
);

-- ---------------------------------------------------------------------------
-- Admin review of flagged trajectories
-- ---------------------------------------------------------------------------
CREATE TABLE public.trajectory_reviews (
    id uuid NOT NULL,
    decision character varying(16) NOT NULL,
    delivery_id uuid NOT NULL,
    flagged boolean NOT NULL,
    flagged_fixes integer NOT NULL,
    note character varying(500),
    peak_score double precision NOT NULL,
    reviewed_at timestamp(6) without time zone NOT NULL,
    reviewed_by uuid NOT NULL,
    threshold double precision NOT NULL,
    total_fixes integer NOT NULL,
    CONSTRAINT trajectory_reviews_pkey PRIMARY KEY (id),
    CONSTRAINT uk_trajectory_reviews_delivery UNIQUE (delivery_id),
    CONSTRAINT trajectory_reviews_decision_check CHECK (((decision)::text = ANY ((ARRAY['CONFIRMED'::character varying, 'DISMISSED'::character varying, 'ESCALATED'::character varying])::text[])))
);

-- ---------------------------------------------------------------------------
-- Route deviation snapshots (independent signal vs OSRM route)
-- ---------------------------------------------------------------------------
CREATE TABLE public.route_deviation_snapshots (
    id uuid NOT NULL,
    computed_at timestamp(6) without time zone NOT NULL,
    delivery_id uuid NOT NULL,
    detail character varying(500) NOT NULL,
    detour_ratio double precision NOT NULL,
    fix_count integer NOT NULL,
    max_deviation_m double precision NOT NULL,
    path_m double precision NOT NULL,
    route_m double precision NOT NULL,
    state character varying(16) NOT NULL,
    data_source character varying(16),
    CONSTRAINT route_deviation_snapshots_pkey PRIMARY KEY (id),
    CONSTRAINT uk_route_deviation_snapshots_delivery UNIQUE (delivery_id)
);

-- ---------------------------------------------------------------------------
-- Delivery proof seal chain + tombstones for erased deliveries
-- ---------------------------------------------------------------------------
CREATE TABLE public.seal_chain_head (
    id bigint NOT NULL,
    head_hash character varying(64),
    last_seq bigint,
    CONSTRAINT seal_chain_head_pkey PRIMARY KEY (id)
);

CREATE TABLE public.seal_tombstone (
    delivery_id uuid NOT NULL,
    client_id uuid,
    courier_id uuid,
    deleted_at timestamp(6) without time zone NOT NULL,
    deleted_by character varying(255),
    delivered_at timestamp(6) without time zone,
    delivered_lat double precision,
    delivered_lng double precision,
    prev_hash character varying(64),
    proof_hash character varying(64) NOT NULL,
    seal_seq bigint NOT NULL,
    tomb_seal character varying(64) NOT NULL,
    CONSTRAINT seal_tombstone_pkey PRIMARY KEY (delivery_id)
);

-- ---------------------------------------------------------------------------
-- Assistant FAQ vector store (also ensured defensively by ChatService)
-- ---------------------------------------------------------------------------
CREATE TABLE public.vector_store (
    id uuid NOT NULL,
    content text,
    metadata jsonb,
    embedding public.vector(768),
    CONSTRAINT vector_store_pkey PRIMARY KEY (id)
);
