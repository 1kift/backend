package io.github.kift.server.api.order.dto;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class OrderBuyerResponseTest {

    @Test
    void 연락처는_앞_3자리와_뒤_4자리만_보여준다() {
        assertThat(OrderBuyerResponse.maskPhone("01012345678")).isEqualTo("010-****-5678");
        assertThat(OrderBuyerResponse.maskPhone("010-1234-5678")).isEqualTo("010-****-5678");
    }

    @Test
    void 연락처가_없거나_너무_짧으면_그대로_둔다() {
        assertThat(OrderBuyerResponse.maskPhone(null)).isNull();
        assertThat(OrderBuyerResponse.maskPhone("1234567")).isEqualTo("1234567");
    }
}
