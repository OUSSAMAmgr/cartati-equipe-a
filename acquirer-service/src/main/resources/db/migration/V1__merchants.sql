-- Commerçants de la banque acquéreur. Chacun est lié à UN utilisateur de user-service (claim sub du JWT,
-- UUID) : c'est ce lien qui autorise un utilisateur MERCHANT à payer pour ce commerçant.
CREATE TABLE merchants (
    merchant_id   VARCHAR(64)  PRIMARY KEY,
    user_id       UUID         NOT NULL,
    name          VARCHAR(120) NOT NULL,
    country       VARCHAR(2)   NOT NULL,
    category_code VARCHAR(4),
    created_by    UUID,
    created_at    TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at    TIMESTAMP WITH TIME ZONE NOT NULL,
    version       BIGINT       NOT NULL,
    -- Un utilisateur n'a qu'un commerçant : deux créations simultanées, une seule passe (409 COMMERCANT_EXISTANT)
    CONSTRAINT uk_merchants_user_id UNIQUE (user_id),
    CONSTRAINT ck_merchants_country CHECK (country ~ '^[A-Z]{2}$')
);
