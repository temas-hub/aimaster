package com.temas.aimaster.payments.upc

class UpcWithdrawalAutomationService(
    private val provider: UpcAccountToCardProvider
) {
    fun withdrawFromMerchantAccount(
        amountMinor: Long,
        recipientCardNumber: String,
        merchantAccountNumber: String,
        merchantName: String,
        merchantIban: String,
        recipientIban: String? = null,
        recipientName: String? = null,
        currencyCode: String = "980",
        surchargeMinor: Long = 0L,
        trackingId: String = defaultTrackingId()
    ): UpcWithdrawalResponse {
        val request = UpcWithdrawalRequest(
            trackingId = trackingId,
            amountMinor = amountMinor,
            recipientCardNumber = recipientCardNumber,
            senderAccountNumber = merchantAccountNumber,
            senderName = merchantName,
            senderIban = merchantIban,
            recipientIban = recipientIban,
            recipientName = recipientName,
            currencyCode = currencyCode,
            surchargeMinor = surchargeMinor
        )
        return provider.withdrawToCard(request)
    }

    companion object {
        fun defaultTrackingId(currentTimeMillis: Long = System.currentTimeMillis()): String {
            return "A2C$currentTimeMillis".take(20)
        }
    }
}
