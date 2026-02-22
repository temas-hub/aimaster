# UPC AccountToCard integration

This module now includes a UPC provider integration for automating withdrawals
from a merchant account to a recipient card, with support for merchant and
recipient IBAN fields in the XML payload.

## Endpoints

- Test: `https://ecg.test.upc.ua/mt/tran`
- Production: `https://secure.upc.ua/mt/tran`

## Environment-based configuration

`UpcProviderConfig.fromEnvironment()` reads:

- `UPC_MERCHANT_ID` (required)
- `UPC_TERMINAL_ID` (required)
- `UPC_ENDPOINT` (optional, overrides `UPC_ENV`)
- `UPC_ENV` (optional: `TEST`/`PRODUCTION`, defaults to test)
- `UPC_CONNECT_TIMEOUT_MS` (optional, default `15000`)
- `UPC_READ_TIMEOUT_MS` (optional, default `30000`)

## Usage example

```kotlin
val provider = UpcAccountToCardProvider(UpcProviderConfig.fromEnvironment())
val service = UpcWithdrawalAutomationService(provider)

val response = service.withdrawFromMerchantAccount(
    amountMinor = 10000, // minor units, e.g. kopiykas
    recipientCardNumber = "5167800000008133",
    recipientIban = "UA463805260000002650600335868", // optional
    merchantAccountNumber = "26385001215533",
    merchantName = "Merchant Legal Name",
    merchantIban = "UA593805260000026203205509917"
)

if (response.approved) {
    println("Withdrawal approved, RRN=${response.rrn}")
}
```

A transfer is considered successful when `statusCode == "000"`.
