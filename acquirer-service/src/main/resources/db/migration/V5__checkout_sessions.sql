-- Boutique publique (CFL-80) : le navigateur du client n'a jamais le JWT du commerçant.
-- 1) Clé publiable du commerçant (publique par nature : elle n'ouvre que des sessions de paiement).
ALTER TABLE merchants ADD COLUMN publishable_key VARCHAR(40);
UPDATE merchants SET publishable_key = 'pk_' || replace(gen_random_uuid()::text, '-', '') WHERE publishable_key IS NULL;
ALTER TABLE merchants ALTER COLUMN publishable_key SET NOT NULL;
ALTER TABLE merchants ADD CONSTRAINT uk_merchants_publishable_key UNIQUE (publishable_key);

-- 2) Session de paiement : commerçant, montant et référence figés à l'ouverture ; transactionId généré par A.
-- Le jeton de session n'est conservé que haché (SHA-256 hex) : une fuite de la base ne permet pas de payer.
CREATE TABLE checkout_sessions (
    session_id      UUID         PRIMARY KEY,
    transaction_id  UUID         NOT NULL,
    merchant_id     VARCHAR(64)  NOT NULL REFERENCES merchants (merchant_id),
    amount          BIGINT       NOT NULL,
    currency        VARCHAR(3)   NOT NULL,
    order_reference VARCHAR(64),
    token_hash      VARCHAR(64)  NOT NULL,
    expires_at      TIMESTAMP WITH TIME ZONE NOT NULL,
    created_at      TIMESTAMP WITH TIME ZONE NOT NULL,
    version         BIGINT       NOT NULL,
    CONSTRAINT uk_checkout_sessions_transaction_id UNIQUE (transaction_id),
    CONSTRAINT ck_checkout_sessions_amount CHECK (amount > 0)
);
