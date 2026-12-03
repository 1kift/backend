package io.github.kift.domain.user.entity;

import io.github.kift.domain.common.BaseEntity;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Entity
@Table(name = "user")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Getter
public class UserEntity extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(unique = true, columnDefinition = "VARCHAR(255)", nullable = false)
    private String email;

    @Column(columnDefinition = "VARCHAR(255)", nullable = false)
    private String password;

    @Column(columnDefinition = "VARCHAR(10)", nullable = false)
    private String name;

    @Column(unique = true, columnDefinition = "VARCHAR(20)", nullable = false)
    private String nickname;

    @Column(unique = true, columnDefinition = "CHAR(11)", nullable = false)
    private String phone;

    @Enumerated(EnumType.STRING)
    @Column(columnDefinition = "VARCHAR(10)", nullable = false)
    private UserRole role;

    // 탈퇴(soft delete) 여부. 탈퇴해도 email/nickname/phone 은 그대로 남아 재사용할 수 없다.
    @Column(nullable = false)
    private boolean deleted;

    @Column(nullable = true)
    private LocalDateTime deletedAt;

    public static UserEntity create(String email, String password, String name, String nickname, String phone) {
        UserEntity user = new UserEntity();
        user.email = email;
        user.password = password;
        user.name = name;
        user.nickname = nickname;
        user.phone = phone;
        user.role = UserRole.USER;
        return user;
    }

    public static UserEntity createAdmin(String email, String password, String name, String nickname, String phone) {
        UserEntity user = new UserEntity();
        user.email = email;
        user.password = password;
        user.name = name;
        user.nickname = nickname;
        user.phone = phone;
        user.role = UserRole.ADMIN;
        return user;
    }

    // email 은 변경할 수 없다. nickname/phone 중복 여부는 호출하는 쪽에서 검사한다.
    public void updateProfile(String name, String nickname, String phone) {
        this.name = name;
        this.nickname = nickname;
        this.phone = phone;
    }

    public void withdraw() {
        this.deleted = true;
        this.deletedAt = LocalDateTime.now();
    }
}
