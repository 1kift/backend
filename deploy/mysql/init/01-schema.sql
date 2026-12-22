-- 운영 MySQL의 초기 스키마. domain 모듈의 엔티티와 맞춘다.
-- deploy/compose.yaml이 /docker-entrypoint-initdb.d에 연결하고, MySQL 컨테이너가
-- 데이터 볼륨이 비어 있을 때 한 번만 MYSQL_DATABASE(kift)에 실행한다.
-- 이미 데이터가 있는 볼륨에는 실행되지 않으므로, 여기를 고쳐도 기존 DB는 바뀌지 않는다.

-- 컨테이너의 기본 문자셋과 상관없이 한글 주석이 깨지지 않게 한다.
SET NAMES utf8mb4;

CREATE TABLE `user` (
    id         BIGINT       NOT NULL AUTO_INCREMENT,
    email      VARCHAR(255) NOT NULL,
    password   VARCHAR(255) NOT NULL,
    name       VARCHAR(10)  NOT NULL,
    nickname   VARCHAR(20)  NOT NULL,
    phone      CHAR(11)     NOT NULL,
    role       VARCHAR(10)  NOT NULL COMMENT 'USER, ADMIN',
    deleted    BIT(1)       NOT NULL,
    deleted_at DATETIME     NULL,
    created_at DATETIME     NOT NULL,
    created_by BIGINT       NOT NULL,
    updated_at DATETIME     NOT NULL,
    updated_by BIGINT       NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_user_email (email),
    UNIQUE KEY uk_user_nickname (nickname),
    UNIQUE KEY uk_user_phone (phone)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

CREATE TABLE refresh_token (
    id         BIGINT      NOT NULL AUTO_INCREMENT,
    user_id    BIGINT      NOT NULL,
    token_hash VARCHAR(64) NOT NULL,
    expires_at DATETIME    NOT NULL,
    created_at DATETIME    NOT NULL,
    created_by BIGINT      NOT NULL,
    updated_at DATETIME    NOT NULL,
    updated_by BIGINT      NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_refresh_token_token_hash (token_hash),
    KEY ix_refresh_token_expires_at (expires_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

CREATE TABLE product (
    id         BIGINT      NOT NULL AUTO_INCREMENT,
    code       VARCHAR(20) NOT NULL,
    name       VARCHAR(20) NOT NULL,
    price      INT         NOT NULL,
    stock      INT         NOT NULL,
    deleted    BIT(1)      NOT NULL,
    created_at DATETIME    NOT NULL,
    created_by BIGINT      NOT NULL,
    updated_at DATETIME    NOT NULL,
    updated_by BIGINT      NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_product_code (code)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

CREATE TABLE event (
    id              BIGINT      NOT NULL AUTO_INCREMENT,
    event_id        CHAR(36)    NOT NULL,
    product_id      BIGINT      NOT NULL,
    price           INT         NOT NULL,
    total_stock     INT         NOT NULL,
    remaining_stock INT         NOT NULL,
    open_at         DATETIME    NOT NULL,
    close_at        DATETIME    NOT NULL,
    status          VARCHAR(20) NOT NULL COMMENT 'OPEN, CLOSED',
    stock_version   BIGINT      NOT NULL COMMENT '재고 낙관적 락 전용 버전',
    created_at      DATETIME    NOT NULL,
    created_by      BIGINT      NOT NULL,
    updated_at      DATETIME    NOT NULL,
    updated_by      BIGINT      NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_event_event_id (event_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

-- uk_orders_user_active_event는 OrderEntity.UK_USER_ACTIVE_EVENT와 이름이 같아야 한다 (중복 주문 판별).
CREATE TABLE orders (
    id              BIGINT       NOT NULL AUTO_INCREMENT,
    order_no        VARCHAR(255) NOT NULL,
    user_id         BIGINT       NOT NULL,
    event_id        BIGINT       NOT NULL,
    active_event_id BIGINT       NULL COMMENT '유효한 주문이면 event_id, 아니면 NULL',
    quantity        INT          NOT NULL,
    total_price     INT          NOT NULL,
    status          VARCHAR(20)  NOT NULL COMMENT 'PENDING, PAID, EXPIRED',
    expired_at      DATETIME     NOT NULL,
    created_at      DATETIME     NOT NULL,
    created_by      BIGINT       NOT NULL,
    updated_at      DATETIME     NOT NULL,
    updated_by      BIGINT       NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_orders_order_no (order_no),
    UNIQUE KEY uk_orders_user_active_event (user_id, active_event_id),
    KEY idx_orders_status_expired_at (status, expired_at),
    KEY idx_orders_user_created (user_id, created_at),
    KEY idx_orders_event_status (event_id, status)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

CREATE TABLE payment (
    id                  BIGINT       NOT NULL AUTO_INCREMENT,
    payment_id          VARCHAR(255) NOT NULL,
    transaction_id      VARCHAR(255) NULL,
    order_id            BIGINT       NOT NULL,
    user_id             BIGINT       NOT NULL,
    payment_status      VARCHAR(20)  NOT NULL COMMENT 'READY, PAID, FAILED, CANCELLED',
    amount              INT          NOT NULL,
    pay_method          VARCHAR(20)  NOT NULL,
    error_message       VARCHAR(255) NULL,
    webhook_store_id    VARCHAR(255) NULL,
    webhook_occurred_at DATETIME     NULL,
    created_at          DATETIME     NOT NULL,
    created_by          BIGINT       NOT NULL,
    updated_at          DATETIME     NOT NULL,
    updated_by          BIGINT       NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_payment_payment_id (payment_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

CREATE TABLE chat (
    id         BIGINT       NOT NULL AUTO_INCREMENT,
    chat_id    CHAR(36)     NOT NULL,
    user_id    BIGINT       NOT NULL,
    content    VARCHAR(255) NOT NULL,
    nickname   VARCHAR(20)  NOT NULL,
    sent_at    DATETIME     NOT NULL COMMENT '실제 채팅 작성 시간',
    created_at DATETIME     NOT NULL,
    created_by BIGINT       NOT NULL,
    updated_at DATETIME     NOT NULL,
    updated_by BIGINT       NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_chat_chat_id (chat_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

CREATE TABLE chat_sanction (
    id            BIGINT      NOT NULL AUTO_INCREMENT,
    evidence_id   BIGINT      NOT NULL,
    sanction_type VARCHAR(20) NOT NULL COMMENT 'WARNING, BAN',
    reason        VARCHAR(30) NOT NULL COMMENT 'SPAM, ABUSE, ADVERTISEMENT, PRIVACY, OTHER',
    expires_at    DATETIME    NULL,
    revoked_at    DATETIME    NULL,
    created_at    DATETIME    NOT NULL,
    created_by    BIGINT      NOT NULL,
    updated_at    DATETIME    NOT NULL,
    updated_by    BIGINT      NOT NULL,
    PRIMARY KEY (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;
