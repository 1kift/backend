package io.github.kift.server.api.order.expire;

/**
 * 만료 처리로 DB에 되돌린 재고. 트랜잭션 커밋 뒤 Redis 재고 복구에 넘긴다.
 *
 * @param eventId  이벤트의 문자열 id (Redis 재고 키에 쓰인다)
 * @param quantity 되돌린 수량
 */
public record RestoredStock(String eventId, int quantity) {
}
