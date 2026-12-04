ALTER TABLE plan_orders
    ADD COLUMN subscription_activation_status VARCHAR(16),
    DROP CONSTRAINT plan_orders_status_check,
    DROP CONSTRAINT plan_orders_settlement_check,
    ADD CONSTRAINT plan_orders_status_check CHECK (status IN ('CREATED', 'PROCESSING', 'SETTLED', 'CANCELLED')),
    ADD CONSTRAINT plan_orders_settlement_check CHECK (
        (status IN ('CREATED', 'CANCELLED') AND settled_at IS NULL)
        OR (status = 'PROCESSING' AND quote_amount > 0 AND settled_at IS NULL)
        OR (status = 'SETTLED' AND settled_at IS NOT NULL AND settled_at >= created_at)
    ),
    ADD CONSTRAINT plan_orders_activation_check CHECK (
        subscription_activation_status IS NULL
        OR (status = 'SETTLED' AND subscription_activation_status IN ('PENDING', 'ACTIVATED'))
    );

CREATE INDEX plan_orders_athlete_id_id_idx ON plan_orders (athlete_id, id DESC);
