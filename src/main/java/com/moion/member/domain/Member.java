package com.moion.member.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.LocalDate;
import java.time.LocalDateTime;

// V1 member 테이블. ddl-auto: validate가 열 타입까지 비교하므로 CHAR·VARCHAR를 직접 지정한다
@Entity
@Table(name = "member")
public class Member {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 254)
    private String email;

    @Column(name = "password_hash", nullable = false, length = 255)
    private String passwordHash;

    @Column(nullable = false, length = 50)
    private String name;

    // String의 기본 매핑은 VARCHAR라서 CHAR(64)로 지정
    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "di_hash", nullable = false, length = 64)
    private String diHash;

    @Column(name = "birth_date", nullable = false)
    private LocalDate birthDate;

    // MySQL에서 enum이 ENUM 타입으로 매핑되지 않도록 VARCHAR(30)으로 지정한다
    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "auth_route", nullable = false, length = 30)
    private AuthRoute authRoute;

    @Column(name = "is_operator", nullable = false)
    private boolean operator;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(nullable = false, length = 30)
    private MemberStatus status;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    protected Member() {

    }

    // 본인인증을 통과한 일반 회원. 운영자 여부는 가입으로 정할 수 없다
    public static Member signUp(String email, String passwordHash, String name, String diHash,
                                LocalDate birthDate, AuthRoute authRoute, LocalDateTime createdAt) {
        Member member = new Member();
        member.email = email;
        member.passwordHash = passwordHash;
        member.name = name;
        member.diHash = diHash;
        member.birthDate = birthDate;
        member.authRoute = authRoute;
        member.operator = false;
        member.status = MemberStatus.ACTIVE;
        member.createdAt = createdAt;
        return member;
    }

    public Long getId() {
        return id;
    }
}
