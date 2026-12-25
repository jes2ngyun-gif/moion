package com.moion.gathering.service;

import com.moion.gathering.dto.InviteJoinResponse;

// created가 true면 이번 요청으로 참여했다(201). false면 이미 참여 중이어서 아무것도 쓰지 않았다(200)
public record JoinResult(boolean created, InviteJoinResponse data) {
}
