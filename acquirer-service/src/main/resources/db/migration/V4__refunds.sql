-- Remboursements demandés par le commerçant (lot L13) : un par refundId (clé primaire = Idempotency-Key),
-- inscrit à la confirmation de la banque. La réponse rejouée est reconstruite depuis cette ligne.
-- merchant_id : relevé journalier (remboursements du jour d'un commerçant).
CREATE TABLE refunds (
    refund_id       UUID         PRIMARY KEY,
    transaction_id  UUID         NOT NULL REFERENCES payments (transaction_id),
    merchant_id     VARCHAR(64)  NOT NULL,
    amount          BIGINT       NOT NULL,
    reason          VARCHAR(255),
    refunded_total  BIGINT       NOT NULL,
    payment_status  VARCHAR(20)  NOT NULL,
    created_at      TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT ck_refunds_amount CHECK (amount > 0 AND refunded_total >= amount)
);
CREATE INDEX ix_refunds_transaction ON refunds (transaction_id, created_at);
CREATE INDEX ix_refunds_merchant_created_at ON refunds (merchant_id, created_at);
