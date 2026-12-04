-- User V19 preserves the original subscription ID as the purchase reference
-- for existing purchases, including requests whose response was lost.
ALTER TABLE plan_orders RENAME COLUMN subscription_id TO purchase_reference;
ALTER TABLE plan_orders RENAME CONSTRAINT plan_orders_subscription_id_key TO plan_orders_purchase_reference_key;
ALTER TABLE plan_orders RENAME CONSTRAINT plan_orders_subscription_id_check TO plan_orders_purchase_reference_check;

ALTER TABLE plan_orders
    DROP CONSTRAINT plan_orders_status_check,
    DROP CONSTRAINT plan_orders_settlement_check,
    ADD CONSTRAINT plan_orders_status_check CHECK (status IN ('CREATED', 'PROCESSING', 'SETTLED')),
    ADD CONSTRAINT plan_orders_settlement_check CHECK (
        (status = 'CREATED' AND settled_at IS NULL)
        OR (status = 'PROCESSING' AND quote_amount > 0 AND settled_at IS NULL)
        OR (status = 'SETTLED' AND settled_at IS NOT NULL AND settled_at >= created_at)
    );
