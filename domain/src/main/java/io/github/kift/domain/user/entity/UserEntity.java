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

    private UserEntity(String email, String password, String name, String nickname, String phone, UserRole role) {
        this.email = email;
        this.password = password;
        this.name = name;
        this.nickname = nickname;
        this.phone = phone;
        this.role = role;
    }

    public static UserEntity create(String email, String password, String name, String nickname, String phone) {
        return new UserEntity(email, password, name, nickname, phone, UserRole.USER);
    }
}
