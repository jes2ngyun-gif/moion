package com.moion.timeslot.config;

import jakarta.validation.constraints.Positive;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

// moion.store.* 설정. 단일 가상 매장의 ID를 서버 설정으로만 정한다(요청자가 바꿀 수 없다)
// 0 이하이면 기동을 거부한다. 그 ID의 매장이 DB에 있는지는 요청 때 확인한다
@Validated
@ConfigurationProperties("moion.store")
public record StoreProperties(@Positive long id) {
}
