-- Disposable MySQL 8.4 fixture before the STEP 1 chat migration.
CREATE TABLE user (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
  email VARCHAR(255) NOT NULL UNIQUE, password VARCHAR(255) NOT NULL,
  name VARCHAR(10) NOT NULL, nickname VARCHAR(20) NOT NULL UNIQUE, phone CHAR(11) NOT NULL UNIQUE,
  role VARCHAR(10) NOT NULL,
  created_at DATETIME(6) NOT NULL, created_by BIGINT NOT NULL, updated_at DATETIME(6) NOT NULL, updated_by BIGINT NOT NULL
) ENGINE=InnoDB;

CREATE TABLE chat (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
  chat_id CHAR(36) NOT NULL UNIQUE, user_id BIGINT NOT NULL, nickname VARCHAR(20) NOT NULL,
  content VARCHAR(255) NOT NULL, sent_at DATETIME(6) NOT NULL,
  created_at DATETIME(6) NOT NULL, created_by BIGINT NOT NULL, updated_at DATETIME(6) NOT NULL, updated_by BIGINT NOT NULL
) ENGINE=InnoDB;

CREATE TABLE product (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
  code VARCHAR(20) NOT NULL UNIQUE, name VARCHAR(20) NOT NULL, price INT NOT NULL, stock INT NOT NULL, deleted BIT NOT NULL,
  created_at DATETIME(6) NOT NULL, created_by BIGINT NOT NULL, updated_at DATETIME(6) NOT NULL, updated_by BIGINT NOT NULL
) ENGINE=InnoDB;

CREATE TABLE event (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
  event_id CHAR(36) NOT NULL UNIQUE, product_id BIGINT NOT NULL, price INT NOT NULL, total_stock INT NOT NULL,
  remaining_stock INT NOT NULL, stock_version BIGINT NOT NULL DEFAULT 0,
  open_at DATETIME(6) NOT NULL, close_at DATETIME(6) NOT NULL, status VARCHAR(20) NOT NULL,
  created_at DATETIME(6) NOT NULL, created_by BIGINT NOT NULL, updated_at DATETIME(6) NOT NULL, updated_by BIGINT NOT NULL
) ENGINE=InnoDB;

CREATE TABLE orders (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
  order_no VARCHAR(255) NOT NULL UNIQUE, user_id BIGINT NOT NULL, event_id BIGINT NOT NULL, product_id BIGINT NOT NULL,
  quantity INT NOT NULL, total_price INT NOT NULL, expired_at DATETIME(6) NOT NULL, status VARCHAR(20) NOT NULL,
  created_at DATETIME(6) NOT NULL, created_by BIGINT NOT NULL, updated_at DATETIME(6) NOT NULL, updated_by BIGINT NOT NULL
) ENGINE=InnoDB;

CREATE TABLE payment (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
  payment_id VARCHAR(255) NOT NULL UNIQUE, transaction_id VARCHAR(255), order_id BIGINT NOT NULL, user_id BIGINT NOT NULL,
  payment_status VARCHAR(20) NOT NULL, amount INT NOT NULL, pay_method VARCHAR(20) NOT NULL, error_message VARCHAR(255),
  webhook_store_id VARCHAR(255), webhook_occurred_at DATETIME(6),
  created_at DATETIME(6) NOT NULL, created_by BIGINT NOT NULL, updated_at DATETIME(6) NOT NULL, updated_by BIGINT NOT NULL
) ENGINE=InnoDB;

INSERT INTO user (id,email,password,name,nickname,phone,role,created_at,created_by,updated_at,updated_by) VALUES
  (17,'legacy@example.test','fixture','Legacy','Legacy','01000000017','USER',NOW(6),0,NOW(6),0);
