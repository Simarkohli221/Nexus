-- =====================================================================
-- V3: what each payment pays for, and how it was processed.
-- =====================================================================

-- An order pays the dues as they were when it was created. On verification each part is
-- subtracted from the current dues, so dues added after the order stay outstanding.
ALTER TABLE payments
    ADD COLUMN library_amount NUMERIC(12,2) NOT NULL DEFAULT 0,
    ADD COLUMN lab_amount     NUMERIC(12,2) NOT NULL DEFAULT 0,
    ADD COLUMN fees_amount    NUMERIC(12,2) NOT NULL DEFAULT 0,
    ADD COLUMN provider       VARCHAR(20)   NOT NULL DEFAULT 'razorpay',
    ADD CONSTRAINT ck_payments_breakdown_non_negative
        CHECK (library_amount >= 0 AND lab_amount >= 0 AND fees_amount >= 0),
    ADD CONSTRAINT ck_payments_breakdown_sum
        CHECK (amount = library_amount + lab_amount + fees_amount),
    ADD CONSTRAINT ck_payments_provider CHECK (provider IN ('razorpay', 'mock'));

COMMENT ON COLUMN payments.provider IS 'razorpay, or mock (development profile only)';
