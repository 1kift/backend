package io.github.kift.domain.product.repository;

import io.github.kift.domain.product.entity.ProductEntity;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

public interface ProductRepository extends JpaRepository<ProductEntity, Long> {

    // 삭제된 상품도 포함해서 검사한다: code 는 unique 제약이라 삭제된 상품의 코드도 재사용할 수 없다.
    boolean existsByCode(String code);

    // 삭제된 상품도 조회된다. 삭제 여부는 호출하는 쪽에서 판단한다 (관리자 조회의 includeDeleted).
    Optional<ProductEntity> findByCode(String code);

    Optional<ProductEntity> findByCodeAndDeletedFalse(String code);

    // 이벤트 생성/수정으로 재고를 바꿀 때 쓴다. 동시에 같은 상품 재고를 바꾸지 못하게 row 락을 건다.
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT p FROM ProductEntity p WHERE p.code = :code AND p.deleted = false")
    Optional<ProductEntity> findForUpdateByCodeAndDeletedFalse(@Param("code") String code);

    // 엔티티를 불러오지 않고 id 만 조회한다.
    // 이벤트 수정에서 두 상품의 락을 id 순서로 잡기 위해 쓴다 (엔티티를 먼저 불러오면 락 조회 후에도 예전 값이 남는다).
    @Query("SELECT p.id FROM ProductEntity p WHERE p.code = :code AND p.deleted = false")
    Optional<Long> findIdByCodeAndDeletedFalse(@Param("code") String code);

    // 이벤트 수정/삭제로 재고를 돌려줄 때 쓴다. 삭제된 상품에도 돌려준다.
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT p FROM ProductEntity p WHERE p.id = :id")
    Optional<ProductEntity> findForUpdateById(@Param("id") Long id);

    /**
     * 관리자 상품 목록 검색.
     * keyword 가 null 이면 전체, 아니면 상품명 또는 코드에 keyword 가 포함된 상품.
     * includeDeleted 가 false 이면 삭제된 상품은 제외한다.
     */
    @Query("""
            SELECT p FROM ProductEntity p
             WHERE (:includeDeleted = true OR p.deleted = false)
               AND (:keyword IS NULL
                    OR p.name LIKE concat('%', :keyword, '%')
                    OR p.code LIKE concat('%', :keyword, '%'))
            """)
    Page<ProductEntity> search(@Param("keyword") String keyword,
                               @Param("includeDeleted") boolean includeDeleted,
                               Pageable pageable);
}
