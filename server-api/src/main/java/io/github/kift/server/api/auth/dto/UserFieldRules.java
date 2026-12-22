package io.github.kift.server.api.auth.dto;

/**
 * 회원 필드의 검증 규칙과 메시지를 모두 여기서 관리한다.
 * 회원가입(SignupRequest), 중복 검사 API(AuthController), 회원 API(user.dto)가 같은 규칙을 쓴다.
 * 길이는 UserEntity 컬럼 정의에 맞춘다.
 */
public final class UserFieldRules {

    private UserFieldRules() {
    }

    // email : VARCHAR(255)
    public static final String EMAIL_REQUIRED = "이메일은 필수입니다.";
    public static final int EMAIL_MAX = 255;
    public static final String EMAIL_MESSAGE = "이메일 형식이 올바르지 않습니다.";

    // password : 8~20자, 공백 없는 ASCII(영문/숫자/특수문자)만 허용, 조합 강제 없음.
    // BCrypt 는 입력 72바이트까지만 처리하므로 ASCII 20자(20바이트)로 제한하면 안전하다. 저장되는 해시는 항상 60자.
    public static final String PASSWORD_REQUIRED = "비밀번호는 필수입니다.";
    public static final String PASSWORD_REGEX = "^[\\x21-\\x7E]{8,20}$";
    public static final String PASSWORD_MESSAGE = "비밀번호는 공백 없이 영문, 숫자, 특수문자로 8~20자여야 합니다.";

    // name : VARCHAR(10)
    public static final String NAME_REQUIRED = "이름은 필수입니다.";
    public static final int NAME_MAX = 10;
    public static final String NAME_MESSAGE = "이름은 10자 이하여야 합니다.";

    // nickname : VARCHAR(20)
    public static final String NICKNAME_REQUIRED = "닉네임은 필수입니다.";
    public static final int NICKNAME_MAX = 20;
    public static final String NICKNAME_MESSAGE = "닉네임은 20자 이하여야 합니다.";

    // phone : CHAR(11), 010 + 숫자 8자리, 하이픈 없이
    public static final String PHONE_REQUIRED = "전화번호는 필수입니다.";
    public static final String PHONE_REGEX = "^010\\d{8}$";
    public static final String PHONE_MESSAGE = "전화번호는 하이픈 없이 010으로 시작하는 11자리 숫자여야 합니다.";

    // 관리자 회원 목록 : name 은 이름 검색어라 컬럼 길이(10)를 넘을 필요가 없다.
    public static final String SEARCH_NAME_MESSAGE = "검색할 이름은 10자 이하여야 합니다.";

    // 관리자 회원 목록 : page 는 0부터, size 는 1~100. 값이 없으면 기본값을 쓴다.
    public static final int DEFAULT_PAGE = 0;
    public static final int DEFAULT_PAGE_SIZE = 20;
    public static final String PAGE_MESSAGE = "페이지 번호는 0 이상이어야 합니다.";
    public static final int PAGE_SIZE_MAX = 100;
    public static final String PAGE_SIZE_MESSAGE = "페이지 크기는 1 이상 100 이하여야 합니다.";
}
