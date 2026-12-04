-- Apply once, after approval, to a schema with user/chat and chat.sent_at already present.
-- MySQL DDL commits implicitly. Check the target schema and back up existing data first.
-- Existing accounts remain active. The primary key and existing unique constraints are unchanged.
ALTER TABLE `user`
    ADD COLUMN deleted BIT(1) NOT NULL DEFAULT b'0',
    ADD COLUMN deleted_at DATETIME(6) NULL;

CREATE INDEX ix_chat_user_id ON chat (user_id);

CREATE TABLE chat_sanction (
    id BIGINT NOT NULL AUTO_INCREMENT,
    evidence_id BIGINT NOT NULL,
    sanction_type VARCHAR(20) NOT NULL,
    reason VARCHAR(30) NOT NULL,
    expires_at DATETIME(6) NULL,
    revoked_at DATETIME(6) NULL,
    created_at DATETIME(6) NOT NULL,
    created_by BIGINT NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    updated_by BIGINT NOT NULL,
    PRIMARY KEY (id),
    INDEX ix_chat_sanction_evidence_id (evidence_id),
    CONSTRAINT fk_chat_sanction_evidence FOREIGN KEY (evidence_id) REFERENCES chat (id)
) ENGINE=InnoDB;
