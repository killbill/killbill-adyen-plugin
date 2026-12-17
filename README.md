# killbill-adyen-plugin
![Maven Central](https://img.shields.io/maven-central/v/org.kill-bill.billing.plugin.java/adyen-plugin?color=blue&label=Maven%20Central)

Plugin to use [Adyen](https://www.adyen.com/) as a gateway.

A full end-to-end integration demo is available [here](https://github.com/killbill/killbill-adyen-demo).

## Kill Bill compatibility

| Plugin version | Kill Bill version |
| -------------: | ----------------: |
| 0.1.y          | 0.14.z            |
| 0.2.y          | 0.15.z            |
| 0.3.y          | 0.16.z            |
| 0.4.y          | 0.17.z            |
| 0.5.y          | 0.18.z            |
| 0.6.y          | 0.19.z            |
| 0.7.y          | 0.20.z            |
| 0.8.y          | 0.22.z            |
| 0.9.y          | 0.22.z            |
| 0.10.y          | 0.24.z            |
| 0.11.y          | 0.26.z            |
| 0.12.y          | 0.26.z            |

**Note:** 
Version `0.8.0` of the plugin uses Adyen classic integration while version `0.9.0` supports the new Adyen checkout, including Drop-in and Components.  It uses [17.3.0 2022-04-07](https://github.com/Adyen/adyen-java-api-library) version of the Adyen SDK and version 68 of the Checkout API.

In 0.11.x, the Java EE `javax` namespace is replaced by the `jakarta` namespace.

**Breaking change in 0.12.0:** `/plugins/adyen-plugin/checkout` now takes the `amount` in the account currency (e.g. `20.00` for CHF 20.00), like all Kill Bill APIs. Earlier versions documented it in minor units (e.g. `2000` for CHF 20.00); if your integration sends minor units, update it before upgrading, otherwise payments are charged 100 times the intended amount (1000 times for currencies with 3 decimals, such as KWD). Amounts with a scale other than 2 (e.g. `10` or `10.5`) are now also converted correctly for purchases and refunds.

**Change in 0.12.0:** payments with a stored token are sent to Adyen with `recurringProcessingModel=Subscription` by default (earlier versions always sent `CardOnFile`), and new tokens are stored for the same model. To keep the previous behaviour, set `org.killbill.billing.plugin.adyen.recurringProcessingModel=CardOnFile` (see the configuration below).

**Change in 0.12.0:** a payment, refund or void that Adyen refuses (HTTP 4xx, for example an invalid API key, an invalid field or a missing token), or that could not be sent, is now recorded as `PLUGIN_FAILURE` with Adyen's error code and message. Earlier versions recorded it as `PENDING`, where it stayed, as no notification follows a refused request. A checkout session that cannot be created now makes `/plugins/adyen-plugin/checkout` return the error. See [Payment status after an Adyen notification](#payment-status-after-an-adyen-notification). Existing databases need the `refusal_reason` column enlarged (see [Requirements](#requirements)).

**Change in 0.12.0:** Adyen chargebacks are recorded in Kill Bill again, as before the Adyen Checkout rewrite (0.9.0): a `CHARGEBACK` notification creates a chargeback on the payment, `CHARGEBACK_REVERSED` reverses it, and `REFUND_FAILED` / `REFUNDED_REVERSED` mark the refund as failed. By default a chargeback does not change the invoice; set `invoicePaymentEnabled=true` to update it too (see [Chargebacks and late refund failures](#chargebacks-and-late-refund-failures)).


## Requirements

The plugin needs a database and does not create its tables automatically. Before starting the plugin for the first time, run the respective DDL on the Kill Bill database:

* MySQL: run [ddl.sql](src/main/resources/ddl.sql).
* PostgreSQL: run [ddl-postgresql.sql](src/main/resources/ddl-postgresql.sql) first to create the required domains, then run [ddl.sql](src/main/resources/ddl.sql) to create the tables.

When upgrading an existing installation to 0.12.0, enlarge the `refusal_reason` column of `adyen_responses`, which now keeps Adyen's full error message:

* MySQL: run [V20261217090000__enlarge_adyen_responses_refusal_reason.sql](src/main/resources/migration/V20261217090000__enlarge_adyen_responses_refusal_reason.sql).
* PostgreSQL: run `alter table adyen_responses alter column refusal_reason type text;`

## Build

```
mvn clean install
```

## Installation

Locally:

```
kpm install_java_plugin adyen --from-source-file target/adyen-plugin-*-SNAPSHOT.jar --destination /var/tmp/bundles
```

## Setup

In order to use the plugin, Adyen credentials are required. You can create a test Adyen account and obtain credentials as explained below:

1. Create a new Adyen test account by signing up [here](https://www.adyen.com/signup). 
2. Create a new merchant account as explained [here](https://docs.adyen.com/account/manage-account-structure#request-merchant-account).
3. Generate API key as explained [here](https://docs.adyen.com/development-resources/api-credentials#generate-api-key). Save the key for future reference.
4. Create a new webhook as explained [here](https://docs.adyen.com/development-resources/webhooks#set-up-notifications-in-your-customer-area). This includes the following steps:
    * Generate an HMAC key and store it for future use. 
    * Configure a username/password in the "Basic Authentication" section and store it for future use. 
    * Configure the server URL (This is the URL where the plugin receives notifications. Typically this should be `http://<KillBill_URL>/plugins/adyen-plugin/notification`)


## Configuration

1. Configure the Adyen plugin with the Adyen credentials obtained above as follows:

```bash
curl -v \
     -X POST \
     -u admin:password \
     -H 'X-Killbill-ApiKey: bob' \
     -H 'X-Killbill-ApiSecret: lazar' \
     -H 'X-Killbill-CreatedBy: admin' \
     -H 'Content-Type: text/plain' \
     -d 'org.killbill.billing.plugin.adyen.apiKey=test_XXX
org.killbill.billing.plugin.adyen.returnUrl=test_XXX
org.killbill.billing.plugin.adyen.merchantAccount=account_XXX
org.killbill.billing.plugin.adyen.hcmaKey=test_XXX
org.killbill.billing.plugin.adyen.captureDelayHours=XX
org.killbill.billing.plugin.adyen.enviroment=TEST
org.killbill.billing.plugin.adyen.password=xxx
org.killbill.billing.plugin.adyen.username=xxx ' \
     http://127.0.0.1:8080/1.0/kb/tenants/uploadPluginConfig/adyen-plugin
```

Where:
* apiKey: API Key generated at step 3
* returnUrl: URL the shopper is sent back to after the Drop-in payment (passed to Adyen's `/sessions` as `returnUrl`). This is your application's URL, not the notification URL
* merchantAccount: Merchant account created at step 2
* hcmaKey: HMAC Key generated at step 4a
* captureDelayHours: desired capture delay in hours after authorisation, between 0 and 168
* enviroment (spelled this way in the property name): environment to use. Possible values are `TEST`/`LIVE`. The default value is `TEST`
* liveEndpointUrlPrefix: required when `enviroment=LIVE`, ignored for `TEST`. Your merchant-specific live endpoint prefix, shown in the Adyen Customer Area under **Developers** > **API URLs** (for example `1797a841fbb37ca7-AdyenDemo`, without `https://` or `-checkout-live.adyenpayments.com`). It can also be set with the `ADYEN_LIVE_ENDPOINT_URL_PREFIX` environment variable. The plugin then calls `https://<prefix>-checkout-live.adyenpayments.com/checkout`. If it is missing, a warning naming the tenant is logged when the configuration is loaded or uploaded, and LIVE calls fail with an error asking for it
* recurringProcessingModel: optional. The Adyen `recurringProcessingModel` sent when a payment method is stored (with `shopperInteraction=Ecommerce`, as the shopper is present) and for later payments with the stored token (with `shopperInteraction=ContAuth`, as Kill Bill starts them without the shopper). Possible values are `Subscription` (payments on a fixed schedule, for a fixed or variable amount, such as invoices charged on each billing cycle), `UnscheduledCardOnFile` (payments on a non-fixed schedule, such as automatic top-ups) and `CardOnFile` (payments started by the shopper with the stored details). The default value is `Subscription`. It can also be set with the `ADYEN_RECURRING_PROCESSING_MODEL` environment variable, and overridden for a single payment (see [Recurring processing model of a single payment](#recurring-processing-model-of-a-single-payment)). An unsupported value is logged as a warning naming the tenant when the configuration is loaded or uploaded, and storing a payment method or paying with a stored token then fails with an error listing the supported values
* invoicePaymentEnabled: optional, `false` by default. Decides whether an Adyen chargeback recorded in Kill Bill (see [Chargebacks and late refund failures](#chargebacks-and-late-refund-failures)) also updates the invoice. With `false`, the chargeback is recorded on the payment only, and the invoice stays as it is. With `true`, a chargeback of a payment linked to an invoice also updates the invoice (it gets a `CHARGED_BACK` invoice payment, and the disputed amount is due again); a payment not linked to an invoice gets the chargeback on the payment only. It can also be set with the `ADYEN_INVOICE_PAYMENT_ENABLED` environment variable
* username / password: a Kill Bill user login (for example `admin` / `password`). The `/checkout` servlet uses these to authenticate against Kill Bill when it creates the first payment. They are not the webhook Basic Authentication credentials from step 4b; the plugin does not check those

For the LIVE environment, set `enviroment` to `LIVE`, use your LIVE API key, merchant account and HMAC key, and add the live endpoint URL prefix:

```
org.killbill.billing.plugin.adyen.enviroment=LIVE
org.killbill.billing.plugin.adyen.liveEndpointUrlPrefix=1797a841fbb37ca7-AdyenDemo
```

### Recurring processing model of a single payment

A payment made through an API call can use a different `recurringProcessingModel` than the tenant setting, with the `recurringProcessingModel` plugin property. Accepted values are `Subscription` and `UnscheduledCardOnFile` (matched ignoring case). `CardOnFile` is not accepted here: these payments are sent with `shopperInteraction=ContAuth`, as Kill Bill starts them without the shopper, while `CardOnFile` is for payments started by the shopper. It remains available in the tenant setting only to keep the behaviour of earlier versions.

The plugin property is passed with `pluginProperty=recurringProcessingModel%3D<value>` on these Kill Bill API calls:

* `POST /1.0/kb/accounts/{accountId}/payments`: a payment with the account's stored payment method
* `POST /1.0/kb/invoices/{invoiceId}/payments`: a payment of one invoice
* `POST /1.0/kb/accounts/{accountId}/invoicePayments`: a payment of all unpaid invoices of the account

For example, a one-off charge with a stored token on a tenant set to `Subscription`:

```
curl -v \
     -X POST \
     -u admin:password \
     -H 'X-Killbill-ApiKey: bob' \
     -H 'X-Killbill-ApiSecret: lazar' \
     -H 'X-Killbill-CreatedBy: admin' \
     -H 'Content-Type: application/json' \
     -d '{"transactionType":"PURCHASE","amount":"10.00","currency":"CHF"}' \
     "http://127.0.0.1:8080/1.0/kb/accounts/<ACCOUNT_ID>/payments?paymentMethodId=<PAYMENT_METHOD_ID>&pluginProperty=recurringProcessingModel%3DUnscheduledCardOnFile"
```

The override only applies to payments made through one of these API calls. Invoices that Kill Bill pays automatically always use the tenant setting. An unsupported value (including `CardOnFile`) fails the payment with an error listing the accepted values.

## Payment status after an Adyen notification

Payments and refunds are recorded as `PENDING` when they are sent to Adyen, except when Adyen refuses the request:

| Adyen's answer to the request | Status in Kill Bill |
| --- | --- |
| Accepted | `PENDING`, until Adyen's notification arrives (see below). |
| Refused, HTTP 4xx (for example an invalid API key, an invalid field or a missing token), or the request could not be sent | `PLUGIN_FAILURE`, with Adyen's error code and message as the transaction's gateway error code and message. Nothing was created on Adyen's side and no notification will follow. Invoice payments are retried on Kill Bill's plugin failure schedule. |
| No answer (network error, timeout) or HTTP 5xx | `PENDING`: the request may have reached Adyen, and Adyen's notification settles it. |

For a checkout session (`/plugins/adyen-plugin/checkout`), any failure to create the session is reported as `PLUGIN_FAILURE`, and the call returns the error: without a session, the shopper cannot pay.

The plugin also keeps Adyen's error code and message of a refused request in the `psp_error_codes` and `refusal_reason` columns of `adyen_responses`, and returns them in the plugin's payment information, as for the response to the request.

When Adyen's notification arrives (for example `AUTHORISATION` or `REFUND`), the plugin:

1. Validates the HMAC signature, stores the notification in the `adyen_notifications` table and, when the notification is the result of the transaction, updates the transaction in the `adyen_responses` table (its `psp_reference` and `transaction_status`).
2. Stores the recurring token on the payment method, if Adyen sent one.
3. For a successful result notification, asks Kill Bill core to reconcile the payment right away, so the transaction moves from `PENDING` to `SUCCESS` without waiting for the Janitor.

The result notification of each transaction is:

| Kill Bill transaction | Result notification |
| --- | --- |
| `PURCHASE` | `AUTHORISATION` |
| `REFUND` | `REFUND` |
| `VOID` | `CANCEL_OR_REFUND` (the plugin sends voids to Adyen's `/reversals` endpoint) |

Any other notification Adyen sends for a transaction, such as the dispute notifications (`NOTIFICATION_OF_CHARGEBACK`, `CHARGEBACK`, ...), `CAPTURE`, `OFFER_CLOSED`, `REFUND_FAILED` or `REFUNDED_REVERSED`, is stored in `adyen_notifications`, and the transaction keeps its own `psp_reference`. Chargebacks and late refund failures are also recorded in Kill Bill (see [Chargebacks and late refund failures](#chargebacks-and-late-refund-failures)); the other notifications leave the transaction as it is.

Failed notifications, and successful ones whose immediate reconciliation fails (the error is logged), are handled by the Kill Bill Janitor. Leaving failures to the Janitor keeps the payment retry schedule of invoice payments. By default the Janitor checks `PENDING` transactions 1 hour after the payment and again 1 day after that. The delays can be shortened with the `org.killbill.payment.janitor.pending.retries` property, for example:

```
org.killbill.payment.janitor.pending.retries=5m,15m,1h,1d
```

See the [payment user guide](https://docs.killbill.io/latest/userguide_payment.html) for details.


### Payment references

When a payment is retrieved with its plugin information (`withPluginInfo=true`, or in Kaui), each transaction has two references:

* First payment reference: the checkout session ID for a payment created through `/plugins/adyen-plugin/checkout`, otherwise the PSP reference Adyen returned when the plugin sent the transaction.
* Second payment reference: the PSP reference from the transaction's result notification. It stays empty until the notification arrives, and for a request that Adyen rejects straight away (`PLUGIN_FAILURE`), which gets no notification.

### Chargebacks and late refund failures

The plugin records these notifications in Kill Bill when Adyen sends them with `success` set to `true`:

| Notification | Change in Kill Bill |
| --- | --- |
| `CHARGEBACK`, for a purchase | A `CHARGEBACK` transaction for the disputed amount and currency of the notification, with the dispute's `pspReference` as external key. With `invoicePaymentEnabled=true` and a payment linked to an invoice, the invoice is updated too (see [Configuration](#configuration)). |
| `CHARGEBACK_REVERSED`, for a purchase | The chargeback the plugin recorded for the dispute is reversed: a failed `CHARGEBACK` transaction with the same external key. If the chargeback updated the invoice, the reversal does too and the invoice is paid again, whatever the current `invoicePaymentEnabled` value. A chargeback recorded another way (for example through the Kill Bill API) is not reversed by the plugin. |
| `REFUND_FAILED` or `REFUNDED_REVERSED`, for a refund | The refund becomes `PAYMENT_FAILURE`, with the event code as gateway error code and Adyen's `reason` as gateway error message. The payment keeps the state of a newer transaction, if any. In `adyen_responses`, the refund keeps its `psp_reference`, its `transaction_status` becomes `ERROR`, and the event code and reason are kept in `psp_error_codes` and `refusal_reason`. The invoice is not changed. |

Kill Bill records one chargeback per payment: a `CHARGEBACK` is ignored while the payment is charged back, and `SECOND_CHARGEBACK` and `NOTIFICATION_OF_CHARGEBACK` are only stored. A notification that Adyen sends again changes nothing more: a dispute already recorded is not recorded again, even after its reversal, and a refund failed by `REFUND_FAILED` or `REFUNDED_REVERSED` stays failed if Adyen sends its `REFUND` notification again. If Kill Bill cannot record the change, the plugin answers with HTTP `500`, so that Adyen sends the notification again.


### Response to Adyen

The HTTP status of the plugin's response tells Adyen whether to send the notification again. Adyen retries a notification that is not accepted for up to 30 days (see [Adyen's webhook troubleshooting](https://docs.adyen.com/development-resources/webhooks/troubleshoot)), so a notification that failed is processed once the problem is fixed:

| Status | Body | When |
|---|---|---|
| `200` | `[accepted]` | The notification is processed, or a retry cannot help: the body is not a valid notification, or its `merchantReference` is not a payment made by Kill Bill (it is not a Kill Bill transaction id) |
| `401` | `[not accepted] invalid HMAC signature` | The HMAC signature is missing or does not match the HMAC key of the tenant (for example after the key was changed in Adyen but not yet in the plugin configuration) |
| `500` | `[not accepted] notification not processed` | No HMAC key is configured for the tenant or it is not a hexadecimal key, a database or Kill Bill error occurred, or no payment is recorded yet for a `merchantReference` that is a Kill Bill transaction id |

The reason is logged by the plugin. Processing a notification that Adyen sends again is safe.

## Testing


### Test Setup

Since Adyen uses webhooks, the plugin's notification URL (`/plugins/adyen-plugin/notification`) needs to be publicly accessible for Adyen to send notifications to it. Thus, testing can be done in one of the following ways:

* **Using AWS**: Test on Kill Bill running on an AWS instance. In this case, you would need to specify the AWS URL (`http://<AWS_INSTANCE_ADDR>:8080/plugins/adyen-plugin/notification`) as the webhook server URL in Adyen.
* **Using ngrok**: If you would like to test on a local installation instead of AWS, you can use [ngrok](https://ngrok.com/) to give your local Kill Bill server a public URL. A free ngrok account is enough. Ngrok can be set up as follows:
    * Install the ngrok agent as explained [here](https://ngrok.com/download). On Windows, ngrok recommends installing it from the Microsoft Store (or with `winget install ngrok -s msstore`).
    * Sign up for a free ngrok account [here](https://dashboard.ngrok.com/signup).
    * Copy your authtoken from the [ngrok dashboard](https://dashboard.ngrok.com/get-started/your-authtoken) and add it to the agent. This is needed only once per machine:
      ```
      ngrok config add-authtoken <YOUR_AUTHTOKEN>
      ```
    * Start a tunnel to Kill Bill (which listens on port `8080`):
      ```
      ngrok http 8080
      ```
    * This displays a message like `Forwarding https://<your-dev-domain> -> http://localhost:8080`, where `<your-dev-domain>` is the domain assigned to your ngrok account (for example `abc123.ngrok-free.dev` or `abc123.ngrok-free.app`). It does not change when ngrok is restarted, so the webhook URL in Adyen only needs to be set once.
    * Specify `https://<your-dev-domain>/plugins/adyen-plugin/notification` as the webhook server URL in Adyen. The URL must include the `/plugins/adyen-plugin/notification` path: with the ngrok domain alone, Adyen's notifications reach Kill Bill's API instead of the plugin and are refused with `401 Unauthorized`.
    * While ngrok is running, the notifications sent by Adyen and the responses of Kill Bill can be viewed at [http://localhost:4040](http://localhost:4040). Any notification can also be replayed from there.

### Testing
1. Build, install and configure the plugin as explained above. Note that either your AWS URL or ngrok URL needs to be specified as the webhook server URL in Adyen.
2. Test the application using the [Kill Bill Adyen Demo](https://github.com/killbill/killbill-adyen-demo) as explained [here](https://github.com/killbill/killbill-adyen-demo/#test).
3. Verify that a new account is created in Kill Bill with a payment in `PENDING` status.
4. If all goes well, Adyen would then send a notification and the plugin converts the `PENDING` payment status to `SUCCESS` in Kill Bill. 
5. Retrieve the payment as follows. `withPluginInfo=true` also triggers the [on-the-fly Janitor](https://docs.killbill.io/latest/userguide_payment.html#_on_the_fly_janitor), which updates the payment status in Kill Bill if the plugin has processed the notification but the immediate update in Kill Bill failed. It does not query Adyen: if the notification never reached the plugin, the payment stays `PENDING` until Adyen delivers it again (Adyen retries webhooks it could not deliver, and they can be resent from the Customer Area):

```
curl \
    -u admin:password \
    -H 'X-Killbill-ApiKey: bob' \
    -H 'X-Killbill-ApiSecret: lazar' \
    -H 'Accept: application/json' \
    'http://127.0.0.1:8080/1.0/kb/payments/<paymentId>?withPluginInfo=true' 
```
6. Verify that the payment status is `SUCCESS`.

## Plugin Internals

This plugin implementation uses [Adyen Web Drop-in](https://docs.adyen.com/online-payments/web-drop-in). It creates the first payment via a servlet using the `/sessions` endpoint as explained [here](https://docs.adyen.com/online-payments/web-drop-in#create-payment-session). If the payment is recurring, it stores the token generated by Adyen so that it can be used multiples times on `/payments` as explained [here](https://docs.adyen.com/online-payments/tokenization/create-and-use-tokens#pay-one-off). After generating the session, the component (UI Drop-in) can be used to send the payment. Adyen will process the received payment and inform the plugin/killbill the result of said payment via a notification. The notification URL needs to be configured in Adyen as explained above.

## Integration

The following steps need to be followed in order to use the Adyen plugin:

1. Ensure that the plugin is installed and configured as explained above.

2. [Create](https://killbill.github.io/slate/?shell#account-create-an-account) a Kill Bill account and save the `accountId` for further use.

3. Create a Kill Bill Payment Method. Specify a `PluginProperty` corresponding to `enableRecurring` if this is going to be a recurring payment (the default value of this property is `false`). Add the `isDefault=true` query parameter if Kill Bill should use this payment method to pay invoices automatically:

```bash
curl -v \
    -X POST \
    -u admin:password \
    -H "X-Killbill-ApiKey: bob" \
    -H "X-Killbill-ApiSecret: lazar" \
    -H "Content-Type: application/json" \
    -H "Accept: application/json" \
    -H "X-Killbill-CreatedBy: demo" \
    -H "X-Killbill-Reason: demo" \
    -H "X-Killbill-Comment: demo" \
    -d '{
  			"accountId": "8785164f-b5d7-4da1-9495-33f5105e8d80",
  			"pluginName": "adyen-plugin",
  			"pluginInfo": {
    			"properties": [
      				{
        				"key": "enableRecurring",
        				"value": "true",
        				"isUpdatable": false
      				}
    			]
  			}
		}' \
    	"http://127.0.0.1:8080/1.0/kb/accounts/8785164f-b5d7-4da1-9495-33f5105e8d80/paymentMethods?isDefault=true" 
```
4. Call `/plugins/adyen-plugin/checkout` to generate a session and create the first payment. Specify the `amount` in the account currency, as for any Kill Bill payment (e.g. `20` or `20.00` for CHF 20.00). The plugin converts it to the [minor units](https://docs.adyen.com/development-resources/currency-codes) Adyen expects:

```bash
curl -v \
     -X POST \
     -u admin:password \
     -H "X-Killbill-ApiKey: bob" \
     -H "X-Killbill-ApiSecret: lazar" \
     -H "Content-Type: application/json" \
     -H "Accept: application/json" \
     -H "X-Killbill-CreatedBy: demo" \
     -H "X-Killbill-Reason: demo" \
     -H "X-Killbill-Comment: demo" \
     "http://127.0.0.1:8080/plugins/adyen-plugin/checkout?kbAccountId=<KB_ACCOUNT_ID>&amount=<amount>&kbPaymentMethodId=<KB_PAYMENT_METHOD_ID>"
```

Note that this creates a payment in Kill Bill for the specified amount in `PENDING` status.

**Note on currency decimals:** The plugin converts amounts using [Adyen's decimals for each currency](https://docs.adyen.com/development-resources/currency-codes) and rounds HALF_UP. For IDR and CVE, Adyen supports no decimals while Kill Bill keeps 2, so these amounts are rounded to whole units (e.g. IDR 1000.50 is charged as IDR 1001). Partial refunds in these currencies can therefore add up to more than the captured amount, in which case Adyen refuses the last refund.

5. Set up a drop-in with the `sessionId` and `sessionData` obtained above as explained [here](https://docs.adyen.com/online-payments/web-drop-in#set-up).

6. Collect customer's payment details via the drop-in. 

7. If the payment is successful, Adyen sends a notification to Kill Bill; the plugin stores the recurring token (if `enableRecurring` was set) and moves the payment from `PENDING` to `SUCCESS`. Payments initiated by Kill Bill afterwards (for example for subscription invoices) use the stored token automatically, provided the payment method is the account's default (see step 3).

## Payment methods tokenised outside the plugin

If the card is tokenised in your own Adyen `/sessions` or `/payments` call (for example before the
Kill Bill account exists), pass the token when creating the Kill Bill payment method:

* `recurringDetailReference`: the Adyen token (`storedPaymentMethodId`)
* `shopperReference`: the `shopperReference` used when Adyen stored the token

```json
"pluginInfo": {
  "properties": [
    { "key": "recurringDetailReference", "value": "K4C5QX3VQL9C5G65" },
    { "key": "shopperReference", "value": "customer-42" }
  ]
}
```

The payment method is marked as recurring and payments initiated by Kill Bill (for example for
subscription invoices) use the token right away; no first payment through `/checkout` is needed.
To have Kill Bill pay invoices with it automatically, create it as the account's default payment
method (`POST /1.0/kb/accounts/{accountId}/paymentMethods?isDefault=true`).
Adyen only accepts a token together with the `shopperReference` it was stored under: without
`shopperReference`, the plugin sends the Kill Bill account id and Adyen refuses the payment
(`800 Contract not found`).


## Credits

Code originally developed by [Wovenware](https://www.wovenware.com/).
