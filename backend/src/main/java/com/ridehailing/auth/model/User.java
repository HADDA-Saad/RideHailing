package com.ridehailing.auth.model;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "users")
@Getter @Setter @NoArgsConstructor
public class User {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(unique = true, nullable = false)
    private String email;

    @Column
    private String password; // Retained for legacy recovery only.
    private String issuer;
    private String externalSubject;
    private boolean onboardingComplete;

    @Enumerated(EnumType.STRING)
    @Column
    private Role role;


}
