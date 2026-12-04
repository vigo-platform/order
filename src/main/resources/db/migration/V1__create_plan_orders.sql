CREATE TABLE plan_orders (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    subscription_id BIGINT NOT NULL UNIQUE CHECK (subscription_id > 0),
    athlete_id BIGINT NOT NULL CHECK (athlete_id > 0),
    plan_id BIGINT NOT NULL CHECK (plan_id > 0),
    coach_id BIGINT NOT NULL CHECK (coach_id > 0),
    quote_title VARCHAR(100) NOT NULL CHECK (btrim(quote_title) <> ''),
    quote_amount BIGINT NOT NULL CHECK (quote_amount >= 0),
    quote_currency VARCHAR(3) NOT NULL CHECK (quote_currency = 'IRR'),
    quote_duration_days INTEGER NOT NULL CHECK (quote_duration_days > 0),
    status VARCHAR(16) NOT NULL CHECK (status IN ('PROCESSING', 'SETTLED')),
    version BIGINT NOT NULL DEFAULT 1 CHECK (version > 0),
    created_at TIMESTAMPTZ NOT NULL DEFAULT statement_timestamp(),
    settled_at TIMESTAMPTZ,
    CONSTRAINT plan_orders_settlement_check CHECK (
        (status = 'PROCESSING' AND quote_amount > 0 AND settled_at IS NULL)
        OR (status = 'SETTLED' AND settled_at IS NOT NULL AND settled_at >= created_at)
    )
);
