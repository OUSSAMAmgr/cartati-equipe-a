-- Paiements de la banque acquéreur : une ligne par transactionId (clé primaire = contrainte d'idempotence).
-- Le paiement y est inscrit EN_ATTENTE AVANT l'appel au switch : un crash pendant l'appel laisse une trace
-- EN_ATTENTE (jamais AUTORISEE) que la récupération reprendra (L10). La première réponse envoyée au client
-- est stockée (statut HTTP + corps) et rejouée telle quelle si la même requête revient.
-- Jamais de PAN complet, de CVV ni d'OTP : PAN masqué uniquement.
CREATE TABLE payments (
    transaction_id       UUID         PRIMARY KEY,
    merchant_id          VARCHAR(64)  NOT NULL REFERENCES merchants (merchant_id),
    order_reference      VARCHAR(64),
    channel              VARCHAR(10)  NOT NULL,
    amount               BIGINT       NOT NULL,
    currency             VARCHAR(3)   NOT NULL,
    masked_pan           VARCHAR(19),
    -- Empreinte SHA-256 de la demande (PAN masqué, expiration, montant, canal, commerçant, référence) :
    -- même transactionId avec une autre demande = 409 IDEMPOTENCY_CONFLICT
    request_hash         VARCHAR(64)  NOT NULL,
    status               VARCHAR(20)  NOT NULL,
    refusal_code         VARCHAR(30),
    pending_reason       VARCHAR(30),
    authorization_code   VARCHAR(6),
    issuer_id            VARCHAR(32),
    otp_expires_at       TIMESTAMP WITH TIME ZONE,
    otp_attempts_left    INTEGER,
    captured_amount      BIGINT       NOT NULL DEFAULT 0,
    refunded_amount      BIGINT       NOT NULL DEFAULT 0,
    switch_latency_ms    BIGINT,
    -- Réponse du POST /payments envoyée la première fois (201 ou 202 + corps JSON), rejouée aux doublons
    response_http_status INTEGER,
    response_body        TEXT,
    created_at           TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at           TIMESTAMP WITH TIME ZONE NOT NULL,
    version              BIGINT       NOT NULL,
    CONSTRAINT ck_payments_amount CHECK (amount > 0),
    CONSTRAINT ck_payments_refusal CHECK ((status = 'REFUSEE') = (refusal_code IS NOT NULL)),
    CONSTRAINT ck_payments_response CHECK ((response_http_status IS NULL) = (response_body IS NULL))
);
-- Espace commerçant et relevé (L13, L20) : paiements d'un commerçant par date ; récupération des EN_ATTENTE (L10)
CREATE INDEX ix_payments_merchant_created_at ON payments (merchant_id, created_at);
CREATE INDEX ix_payments_status_updated_at ON payments (status, updated_at);
