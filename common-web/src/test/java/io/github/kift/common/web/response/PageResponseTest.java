package io.github.kift.common.web.response;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class PageResponseTest {

    @Test
    void 결과가_없으면_전체_페이지는_0이고_다음_페이지가_없다() {
        PageResponse<String> response = PageResponse.of(List.of(), 0, 20, 0);

        assertThat(response.totalPages()).isZero();
        assertThat(response.hasNext()).isFalse();
    }

    @Test
    void 나머지가_있으면_페이지를_올림한다() {
        PageResponse<String> response = PageResponse.of(List.of("a"), 0, 20, 21);

        assertThat(response.totalPages()).isEqualTo(2);
        assertThat(response.hasNext()).isTrue();
    }

    @Test
    void 딱_나누어떨어지는_마지막_페이지는_다음_페이지가_없다() {
        PageResponse<String> response = PageResponse.of(List.of("a"), 1, 20, 40);

        assertThat(response.totalPages()).isEqualTo(2);
        assertThat(response.hasNext()).isFalse();
    }

    @Test
    void 전체_페이지보다_뒤를_요청하면_빈_목록이고_다음_페이지가_없다() {
        PageResponse<String> response = PageResponse.of(List.of(), 5, 20, 40);

        assertThat(response.content()).isEmpty();
        assertThat(response.hasNext()).isFalse();
    }
}
