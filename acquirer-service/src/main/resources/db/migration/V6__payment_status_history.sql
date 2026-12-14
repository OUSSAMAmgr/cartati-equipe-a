-- Historique des statuts d'un paiement (CFL-81, détail de l'espace commerçant).
-- Alimenté par un trigger, dans la transaction même de l'écriture du paiement : aucune voie d'écriture
-- (réponse du switch, événement Kafka, récupération, capture, remboursement, annulation) ne peut l'oublier,
-- et l'historique ne peut pas diverger du paiement (même commit ou même rollback).
CREATE TABLE payment_status_history (
    id             BIGSERIAL    PRIMARY KEY,
    transaction_id UUID         NOT NULL REFERENCES payments (transaction_id) ON DELETE CASCADE,
    status         VARCHAR(20)  NOT NULL,
    refusal_code   VARCHAR(30),
    pending_reason VARCHAR(30),
    changed_at     TIMESTAMP WITH TIME ZONE NOT NULL
);
CREATE INDEX ix_payment_status_history_tx ON payment_status_history (transaction_id, id);

CREATE FUNCTION record_payment_status() RETURNS trigger AS $$
BEGIN
    IF TG_OP = 'INSERT'
       OR NEW.status IS DISTINCT FROM OLD.status
       OR NEW.refusal_code IS DISTINCT FROM OLD.refusal_code
       OR NEW.pending_reason IS DISTINCT FROM OLD.pending_reason THEN
        INSERT INTO payment_status_history (transaction_id, status, refusal_code, pending_reason, changed_at)
        VALUES (NEW.transaction_id, NEW.status, NEW.refusal_code, NEW.pending_reason, NEW.updated_at);
    END IF;
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_payment_status_history
    AFTER INSERT OR UPDATE ON payments
    FOR EACH ROW EXECUTE FUNCTION record_payment_status();

-- Paiements déjà présents : leur statut courant devient la première entrée de l'historique
INSERT INTO payment_status_history (transaction_id, status, refusal_code, pending_reason, changed_at)
SELECT transaction_id, status, refusal_code, pending_reason, updated_at FROM payments;

-- Liste de l'espace commerçant filtrée par statut (ADMIN, AGENT : tous commerçants)
CREATE INDEX ix_payments_status_created_at ON payments (status, created_at);
