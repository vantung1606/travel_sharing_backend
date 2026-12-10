package com.wayfare.modules.auth.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Set;

@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class AuthResponse {

    private String token;
    private Long id;
    private String email;
    private String fullName;
    private String handle;
    private String avatar;
    private String tier;
    private Long xp;
    private Long itinerariesCount;
    private Long postsCount;
    private Long followersCount;
    private Set<String> roles;
    private Set<String> permissions;
}
