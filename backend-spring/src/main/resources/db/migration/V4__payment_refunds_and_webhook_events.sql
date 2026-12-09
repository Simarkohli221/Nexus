-- Refunds reported by Razorpay webhooks, and an audit/idempotency log of webhook events.

ALTER TABLE payments DROP CONSTRAINT ck_payments_status;
ALTER TABLE payments
    ADD COLUMN refunded_at TIMESTAMPTZ,
    ADD CONSTRAINT ck_payments_status CHECK (status IN ('created', 'paid', 'failed', 'refunded')),
    ADD CONSTRAINT ck_payments_refunded_complete
        CHECK (status <> 'refunded'
               OR (razorpay_payment_id IS NOT NULL AND paid_at IS NOT NULL AND refunded_at IS NOT NULL));

-- One row per Razorpay event id (x-razorpay-event-id): the unique key makes redelivered
-- events no-ops. Only events with a valid signature are recorded.
CREATE TABLE payment_webhook_events (
    id                  CHAR(24)     NOT NULL,
    event_id            VARCHAR(64)  NOT NULL,
    event_type          VARCHAR(64)  NOT NULL,
    razorpay_order_id   VARCHAR(64),
    razorpay_payment_id VARCHAR(64),
    status              VARCHAR(20)  NOT NULL,
    outcome             VARCHAR(40),
    detail              TEXT,
    attempts            INTEGER      NOT NULL DEFAULT 1,
    received_at         TIMESTAMPTZ  NOT NULL DEFAULT now(),
    claimed_at          TIMESTAMPTZ  NOT NULL DEFAULT now(),
    processed_at        TIMESTAMPTZ,

    CONSTRAINT pk_payment_webhook_events PRIMARY KEY (id),
    CONSTRAINT ck_payment_webhook_events_id_format CHECK (id ~ '^[0-9a-f]{24}$'),
    CONSTRAINT uq_payment_webhook_events_event UNIQUE (event_id),
    CONSTRAINT ck_payment_webhook_events_status
        CHECK (status IN ('processing', 'processed', 'ignored', 'failed')),
    CONSTRAINT ck_payment_webhook_events_attempts CHECK (attempts >= 1)
);

CREATE INDEX ix_payment_webhook_events_order ON payment_webhook_events (razorpay_order_id);
CREATE INDEX ix_payment_webhook_events_payment ON payment_webhook_events (razorpay_payment_id);

COMMENT ON TABLE payment_webhook_events IS
    'Verified Razorpay webhook deliveries: processing state, outcome and detail for audit';
