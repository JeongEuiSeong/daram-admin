package com.example.receiver.dto.outbound;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PgChargeRequest {
    private String orderId;
    private Long amount;
    private String cardNumber;
    private String currency;
}
