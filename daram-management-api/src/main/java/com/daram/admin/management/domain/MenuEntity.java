package com.daram.admin.management.domain;

import jakarta.persistence.*;
import lombok.*;

import java.time.Instant;

@Entity
@Table(name = "menus")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class MenuEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "menu_code", nullable = false, unique = true, length = 64)
    private String menuCode;

    @Column(name = "menu_name", nullable = false, length = 128)
    private String menuName;

    @Column(name = "path", nullable = false, length = 128)
    private String path;

    @Column(name = "order_no", nullable = false)
    @Builder.Default
    private Integer orderNo = 1;

    @Column(name = "api_patterns", length = 512)
    private String apiPatterns;

    @Column(name = "icon", length = 64)
    private String icon;

    @Column(name = "created_at", nullable = false)
    @Builder.Default
    private Instant createdAt = Instant.now();
}
