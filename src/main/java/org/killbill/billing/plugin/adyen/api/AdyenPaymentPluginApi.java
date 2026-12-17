/*
 * Copyright 2020-2023 Equinix, Inc
 * Copyright 2014-2023 The Billing Project, LLC
 *
 * The Billing Project licenses this file to you under the Apache License, version 2.0
 * (the "License"); you may not use this file except in compliance with the
 * License.  You may obtain a copy of the License at:
 *
 *    http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS, WITHOUT
 * WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.  See the
 * License for the specific language governing permissions and limitations
 * under the License.
 */
package org.killbill.billing.plugin.adyen.api;

import static org.killbill.billing.plugin.adyen.core.resources.AdyenCheckoutService.IS_CHECKOUT;

import com.adyen.constants.ApiConstants;
import com.adyen.model.notification.NotificationRequest;
import com.adyen.model.notification.NotificationRequestItem;
import com.adyen.notification.NotificationHandler;
import com.adyen.util.HMACValidator;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import java.math.BigDecimal;
import java.net.HttpURLConnection;
import java.security.SignatureException;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import org.joda.time.DateTime;
import org.killbill.billing.catalog.api.Currency;
import org.killbill.billing.osgi.libs.killbill.OSGIConfigPropertiesService;
import org.killbill.billing.osgi.libs.killbill.OSGIKillbillAPI;
import org.killbill.billing.payment.api.Payment;
import org.killbill.billing.payment.api.PaymentMethodPlugin;
import org.killbill.billing.payment.api.PluginProperty;
import org.killbill.billing.payment.api.TransactionType;
import org.killbill.billing.payment.plugin.api.GatewayNotification;
import org.killbill.billing.payment.plugin.api.HostedPaymentPageFormDescriptor;
import org.killbill.billing.payment.plugin.api.PaymentMethodInfoPlugin;
import org.killbill.billing.payment.plugin.api.PaymentPluginApiException;
import org.killbill.billing.payment.plugin.api.PaymentPluginStatus;
import org.killbill.billing.payment.plugin.api.PaymentTransactionInfoPlugin;
import org.killbill.billing.plugin.adyen.api.exceptions.PaymentMethodException;
import org.killbill.billing.plugin.adyen.client.GatewayProcessor;
import org.killbill.billing.plugin.adyen.client.GatewayProcessorFactory;
import org.killbill.billing.plugin.adyen.core.AdyenActivator;
import org.killbill.billing.plugin.adyen.core.AdyenConfigProperties;
import org.killbill.billing.plugin.adyen.core.AdyenConfigurationHandler;
import org.killbill.billing.plugin.adyen.dao.AdyenDao;
import org.killbill.billing.plugin.adyen.dao.gen.tables.AdyenPaymentMethods;
import org.killbill.billing.plugin.adyen.dao.gen.tables.AdyenResponses;
import org.killbill.billing.plugin.adyen.dao.gen.tables.records.AdyenPaymentMethodsRecord;
import org.killbill.billing.plugin.adyen.dao.gen.tables.records.AdyenResponsesRecord;
import org.killbill.billing.plugin.api.PluginCallContext;
import org.killbill.billing.plugin.api.PluginProperties;
import org.killbill.billing.plugin.api.payment.PluginGatewayNotification;
import org.killbill.billing.plugin.api.payment.PluginPaymentPluginApi;
import org.killbill.billing.util.callcontext.CallContext;
import org.killbill.billing.util.callcontext.TenantContext;
import org.killbill.clock.Clock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import com.google.common.annotations.VisibleForTesting;


public class AdyenPaymentPluginApi
    extends PluginPaymentPluginApi<
        AdyenResponsesRecord, AdyenResponses, AdyenPaymentMethodsRecord, AdyenPaymentMethods> {

  private static final Logger logger = LoggerFactory.getLogger(AdyenPaymentPluginApi.class);
  public static final String INTERNAL = "INTERNAL";
  public static final String SESSION_DATA = "sessionData";
  public static final String RECURRING_DATA = "recurring.recurringDetailReference";
  // Response that tells Adyen the notification is accepted (not sent again)
  public static final String NOTIFICATION_ACCEPTED = "[accepted]";
  private static final Pattern KILL_BILL_TRANSACTION_ID =
      Pattern.compile(
          "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");
  // Event that reports the result of each transaction type the plugin sends to Adyen (a void is
  // sent to /reversals, whose result event is CANCEL_OR_REFUND)
  private static final Map<String, String> RESULT_EVENT_CODES =
      ImmutableMap.of(
          TransactionType.PURCHASE.name(), NotificationRequestItem.EVENT_CODE_AUTHORISATION,
          TransactionType.REFUND.name(), NotificationRequestItem.EVENT_CODE_REFUND,
          TransactionType.VOID.name(), NotificationRequestItem.EVENT_CODE_CANCEL_OR_REFUND);
  public static final String ENABLE_RECURRING = "enableRecurring";
  // Token and shopper reference of a payment method tokenised outside the plugin (for example in
  // the merchant's own Adyen /sessions call), passed as plugin properties on addPaymentMethod.
  public static final String RECURRING_DETAIL_REFERENCE = "recurringDetailReference";
  public static final String SHOPPER_REFERENCE = "shopperReference";
  // Optional plugin property on a payment call: the Adyen recurringProcessingModel for this payment
  // only, instead of the tenant setting
  public static final String RECURRING_PROCESSING_MODEL = "recurringProcessingModel";
  // Values accepted for that plugin property. These payments are sent with ContAuth (started
  // without the shopper), so CardOnFile (started by the shopper) is only allowed in the tenant
  // setting, to keep the behaviour of earlier versions
  private static final List<String> RECURRING_PROCESSING_MODEL_OVERRIDES =
      List.of("Subscription", "UnscheduledCardOnFile");
  protected static final ObjectMapper objectMapper = new ObjectMapper();
  private final AdyenConfigurationHandler adyenConfigurationHandler;
  private final AdyenDao adyenDao;

  public AdyenPaymentPluginApi(
      final AdyenConfigurationHandler adyenConfigPropertiesConfigurationHandler,
      final OSGIKillbillAPI killbillAPI,
      final OSGIConfigPropertiesService configProperties,
      final Clock clock,
      final AdyenDao dao) {
    super(killbillAPI, configProperties, clock, dao);
    this.adyenConfigurationHandler = adyenConfigPropertiesConfigurationHandler;
    this.adyenDao = dao;
  }

  @Override
  public List<PaymentTransactionInfoPlugin> getPaymentInfo(
      final UUID kbAccountId,
      final UUID kbPaymentId,
      final Iterable<PluginProperty> properties,
      final TenantContext context)
      throws PaymentPluginApiException {
    logger.info("[getPaymentInfo] getPaymentInfo for account {}", kbAccountId);
    final List<AdyenResponsesRecord> records;

    List<PaymentTransactionInfoPlugin> result = new ArrayList<>();
    try {

      records = this.adyenDao.getSuccessfulPurchaseResponseList(kbPaymentId, context.getTenantId());
      if (records == null || records.isEmpty()) {

        return new ArrayList<>();
      }
      for (AdyenResponsesRecord record : records) {
        Map<String, String> additionalDataMap =
            this.getAdditionalDataMap(record.getAdditionalData());
        List<PluginProperty> pluginProperty = this.mapToPluginPropertyList(additionalDataMap);
        PaymentTransactionInfoPlugin infoPlugin =
            new AdyenPaymentTransactionInfoPlugin(
                record,
                kbPaymentId,
                UUID.fromString(record.getKbPaymentTransactionId()),
                TransactionType.valueOf(record.getTransactionType()),
                record.getAmount(),
                record.getCurrency() != null ? Currency.valueOf(record.getCurrency()) : null,
                PaymentPluginStatus.valueOf(record.getTransactionStatus()),
                record.getRefusalReason(),
                record.getPspErrorCodes(),
                record.getSessionId(),
                null,
                DateTime.parse(record.getCreatedDate().toString()),
                DateTime.parse(record.getCreatedDate().toString()),
                pluginProperty);
        result.add(infoPlugin);
      }

    } catch (SQLException e) {
      logger.error("Error trying to access de DB ", e);
    }

    return result;
  }

  @Override
  protected PaymentTransactionInfoPlugin buildPaymentTransactionInfoPlugin(
      final AdyenResponsesRecord adyenRecord) {
    return AdyenPaymentTransactionInfoPlugin.build(adyenRecord);
  }

  @Override
  public PaymentMethodPlugin getPaymentMethodDetail(
      final UUID kbAccountId,
      final UUID kbPaymentMethodId,
      final Iterable<PluginProperty> properties,
      final TenantContext context)
      throws PaymentPluginApiException {
    logger.info("[getPaymentMethodDetail] Getting Payment Method Detail");
    AdyenPaymentMethodsRecord record;
    try {
      record = dao.getPaymentMethod(kbPaymentMethodId, context.getTenantId());

    } catch (final SQLException e) {
      logger.error(
          "[getPaymentMethodDetail] Unable to retrieve payment method for kbPaymentMethodId {} {} ",
          kbPaymentMethodId,
          e.getMessage());
      throw new PaymentPluginApiException(
          "Unable to retrieve payment method for kbPaymentMethodId " + kbPaymentMethodId, e);
    }

    if (record == null) {
      // return error if null
      return new AdyenPaymentMethodPlugin(
          kbPaymentMethodId, null, false, ImmutableList.<PluginProperty>of());
    } else {
      return buildPaymentMethodPlugin(record);
    }
  }

  @Override
  protected PaymentMethodPlugin buildPaymentMethodPlugin(
      final AdyenPaymentMethodsRecord adyenRecord) {
    return AdyenPaymentMethodPlugin.build(adyenRecord);
  }

  @Override
  protected PaymentMethodInfoPlugin buildPaymentMethodInfoPlugin(
      final AdyenPaymentMethodsRecord adyenRecord) {
    return AdyenPaymentMethodInfoPlugin.build(adyenRecord);
  }

  @Override
  public void addPaymentMethod(
      UUID kbAccountId,
      UUID kbPaymentMethodId,
      PaymentMethodPlugin paymentMethodProps,
      boolean setDefault,
      Iterable<PluginProperty> properties,
      CallContext context)
      throws PaymentPluginApiException {
    logger.info("[addPaymentMethod] Adding Payment Method");
    final Map<String, String> mergedProperties =
        PluginProperties.toStringMap(paymentMethodProps.getProperties(), properties);
    boolean recurring;
    if (this.adyenConfigurationHandler.getConfigurable(context.getTenantId()).getHMACKey() == null
        || this.adyenConfigurationHandler.getConfigurable(context.getTenantId()).getApiKey() == null
        || this.adyenConfigurationHandler
                .getConfigurable(context.getTenantId())
                .getMerchantAccount()
            == null
        || this.adyenConfigurationHandler.getConfigurable(context.getTenantId()).getReturnUrl()
            == null) {
      throw new PaymentMethodException(
          "Missing one or more configuration properties (HMAC KEY/ Api Key / Merchant Account / Return URL) ");
    }
    final String recurringDetailReference = mergedProperties.get(RECURRING_DETAIL_REFERENCE);
    final boolean hasToken =
        recurringDetailReference != null && !recurringDetailReference.trim().isEmpty();
    if (hasToken
        || (mergedProperties.get(ENABLE_RECURRING) != null
            && mergedProperties.get(ENABLE_RECURRING).equals("true"))) {
      recurring = true;
    } else {
      recurring = false;
    }
    try {
      // A payment method tokenised outside the plugin gets its token in the same insert, instead
      // of waiting for an AUTHORISATION notification of a plugin-initiated payment. A single
      // write means a failed creation leaves no row behind, so it can be retried with the same id.
      this.adyenDao.addPaymentMethod(
          kbAccountId,
          kbPaymentMethodId,
          mergedProperties,
          recurring,
          context.getTenantId(),
          setDefault,
          hasToken ? recurringDetailReference.trim() : null);
    } catch (SQLException e) {

      throw new PaymentMethodException("[addPaymentMethod] Error inserting payment method", e);
    }
  }

  @Override
  protected String getPaymentMethodId(final AdyenPaymentMethodsRecord adyenRecord) {
    return adyenRecord.getKbPaymentMethodId();
  }

  @Override
  public void deletePaymentMethod(
      final UUID kbAccountId,
      final UUID kbPaymentMethodId,
      final Iterable<PluginProperty> properties,
      final CallContext context)
      throws PaymentPluginApiException {
    logger.info("[deletePaymentMethod] Deleting Payment Method");
    try {
      this.adyenDao.updateIsDeletePaymentMethod(kbPaymentMethodId, context.getTenantId());
    } catch (SQLException e) {
      logger.error("{}", e.getMessage(), e);
    }
    super.deletePaymentMethod(kbAccountId, kbPaymentMethodId, properties, context);
  }

  @Override
  public List<PaymentMethodInfoPlugin> getPaymentMethods(
      final UUID kbAccountId,
      final boolean refreshFromGateway,
      final Iterable<PluginProperty> properties,
      final CallContext context)
      throws PaymentPluginApiException {
    logger.info("[getPaymentMethods] Getting Payment Method");
    /* Disabled and returning only the methods in db. Normally, we would synch gateway payment methods with db payment methods */
    return super.getPaymentMethods(kbAccountId, false, properties, context);
  }

  @Override
  public PaymentTransactionInfoPlugin authorizePayment(
      final UUID kbAccountId,
      final UUID kbPaymentId,
      final UUID kbTransactionId,
      final UUID kbPaymentMethodId,
      final BigDecimal amount,
      final Currency currency,
      final Iterable<PluginProperty> properties,
      final CallContext context)
      throws PaymentPluginApiException {
    return AdyenPaymentTransactionInfoPlugin.unImplementedAPI(TransactionType.AUTHORIZE);
  }

  @Override
  public PaymentTransactionInfoPlugin capturePayment(
      final UUID kbAccountId,
      final UUID kbPaymentId,
      final UUID kbTransactionId,
      final UUID kbPaymentMethodId,
      final BigDecimal amount,
      final Currency currency,
      final Iterable<PluginProperty> properties,
      final CallContext context)
      throws PaymentPluginApiException {
    return AdyenPaymentTransactionInfoPlugin.unImplementedAPI(TransactionType.CAPTURE);
  }

  @Override
  public PaymentTransactionInfoPlugin purchasePayment(
      final UUID kbAccountId,
      final UUID kbPaymentId,
      final UUID kbTransactionId,
      final UUID kbPaymentMethodId,
      final BigDecimal amount,
      final Currency currency,
      final Iterable<PluginProperty> properties,
      final CallContext context)
      throws PaymentPluginApiException {
    logger.info("Purchase Payment for account {}", kbAccountId);
    final Map<String, String> mergedProperties = PluginProperties.toStringMap(properties);
    final String recurringProcessingModel = getRecurringProcessingModelOverride(mergedProperties);
    AdyenPaymentMethodsRecord paymentMethodRecord = null;
    try {
      paymentMethodRecord = this.adyenDao.getPaymentMethod(kbPaymentMethodId.toString());
    } catch (SQLException e1) {
      logger.error("[purchasePayment]  encountered a database error ", e1);
      return AdyenPaymentTransactionInfoPlugin.cancelPaymentTransactionInfoPlugin(
          TransactionType.PURCHASE, "[purchasePayment]  encountered a database error ");
    }
    GatewayProcessor gatewayProcessor = getGatewayProcessor(context.getTenantId());
    ProcessorInputDTO input =
        gatewayProcessor.validateData(
            adyenConfigurationHandler, mergedProperties, kbPaymentMethodId, kbAccountId);
    if (paymentMethodRecord.getIsRecurring() != 48) {
      input.setPaymentMethod(PaymentMethod.RECURRING);
    } else {
      input.setPaymentMethod(PaymentMethod.ONE_TIME);
    }
    input.setAmount(amount);
    input.setKbTransactionId(kbTransactionId.toString());
    input.setCurrency(currency);
    input.setKbAccountId(kbAccountId.toString());
    input.setRecurringProcessingModel(recurringProcessingModel);
    List<PluginProperty> formFields = new ArrayList<>();
    ProcessorOutputDTO outputDTO = null;
    if (mergedProperties.get(IS_CHECKOUT) != null
        && mergedProperties.get(IS_CHECKOUT).equals("true")) {
      outputDTO = gatewayProcessor.processPayment(input);
      if (outputDTO.getAdditionalData() != null) {
        formFields.add(
            new PluginProperty(
                SESSION_DATA, outputDTO.getAdditionalData().get(SESSION_DATA), false));
      }
    } else {
      input.setRecurringData(getStoredToken(paymentMethodRecord));
      // Adyen only accepts a stored token with the shopperReference it was stored under. For
      // payment methods tokenised outside the plugin, that reference was given at creation;
      // otherwise the plugin stored the token under the Kill Bill account id.
      // Note: the processor sends input.getKbAccountId() to Adyen as the shopperReference.
      input.setKbAccountId(getShopperReference(paymentMethodRecord, kbAccountId));
      outputDTO = gatewayProcessor.processOneTimePayment(input);
    }
    final PaymentPluginStatus status = initialStatus(outputDTO);

    AdyenResponsesRecord adyenRecord = null;
    try {
      adyenRecord =
          this.adyenDao.addResponse(
              kbAccountId,
              kbPaymentId,
              kbTransactionId,
              TransactionType.PURCHASE,
              amount,
              currency,
              status,
              outputDTO.getFirstPaymentReferenceId(),
              outputDTO,
              context.getTenantId());
    } catch (SQLException e) {
      logger.error("[purchasePayment]  encountered a database error ", e);
      return AdyenPaymentTransactionInfoPlugin.cancelPaymentTransactionInfoPlugin(
          TransactionType.PURCHASE, "[purchasePayment]  encountered a database error ");
    }
    return new AdyenPaymentTransactionInfoPlugin(
        adyenRecord,
        kbPaymentId,
        kbTransactionId,
        TransactionType.PURCHASE,
        amount,
        currency,
        status,
        outputDTO.getGatewayError(),
        outputDTO.getGatewayErrorCode(),
        outputDTO.getFirstPaymentReferenceId(),
        outputDTO.getSecondPaymentReferenceId(),
        DateTime.now(),
        DateTime.now(),
        formFields);
  }

  /**
   * Status of a transaction just sent to Adyen: CANCELED when Adyen refused the request (nothing
   * was created on Adyen's side, see #165), otherwise PENDING until Adyen's webhook arrives.
   */
  private static PaymentPluginStatus initialStatus(final ProcessorOutputDTO outputDTO) {
    return outputDTO.getStatus() != null ? outputDTO.getStatus() : PaymentPluginStatus.PENDING;
  }

  /** The processor that sends this tenant's requests to Adyen (overridden in tests). */
  @VisibleForTesting
  protected GatewayProcessor getGatewayProcessor(final UUID kbTenantId) {
    return GatewayProcessorFactory.get(adyenConfigurationHandler.getConfigurable(kbTenantId));
  }

  /**
   * Returns the recurringProcessingModel passed as plugin property for this payment (which
   * overrides the tenant setting), or null when it is not passed.
   */
  @VisibleForTesting
  static String getRecurringProcessingModelOverride(final Map<String, String> properties)
      throws PaymentPluginApiException {
    final String value = properties.get(RECURRING_PROCESSING_MODEL);
    if (value == null || value.trim().isEmpty()) {
      return null;
    }

    final String model = AdyenConfigProperties.toRecurringProcessingModel(value);
    if (model == null || !RECURRING_PROCESSING_MODEL_OVERRIDES.contains(model)) {
      throw new PaymentPluginApiException(
          INTERNAL,
          "Invalid plugin property "
              + RECURRING_PROCESSING_MODEL
              + "="
              + value
              + ": use one of "
              + RECURRING_PROCESSING_MODEL_OVERRIDES);
    }
    return model;
  }

  @Override
  public PaymentTransactionInfoPlugin voidPayment(
      final UUID kbAccountId,
      final UUID kbPaymentId,
      final UUID kbTransactionId,
      final UUID kbPaymentMethodId,
      final Iterable<PluginProperty> properties,
      final CallContext context)
      throws PaymentPluginApiException {
    logger.info("Refund Payment for account {}", kbAccountId);
    AdyenResponsesRecord adyenRecord = null;

    try {
      adyenRecord = this.adyenDao.getSuccessfulPurchaseResponse(kbPaymentId, context.getTenantId());
      if (adyenRecord == null) {
        logger.error("[voidPayment] Purchase do not exists");
        return AdyenPaymentTransactionInfoPlugin.cancelPaymentTransactionInfoPlugin(
            TransactionType.VOID, "Purchase do not exists");
      }

    } catch (SQLException e) {
      logger.error("[voidPayment]  but we encountered a database error", e);
      return AdyenPaymentTransactionInfoPlugin.cancelPaymentTransactionInfoPlugin(
          TransactionType.VOID, "[voidPayment] but we encountered a database error");
    }

    final Map<String, String> mergedProperties = PluginProperties.toStringMap(properties);
    GatewayProcessor gatewayProcessor = getGatewayProcessor(context.getTenantId());

    ProcessorInputDTO input =
        gatewayProcessor.validateData(
            adyenConfigurationHandler, mergedProperties, kbPaymentMethodId, kbAccountId);
    input.setPspReference(adyenRecord.getPspReference());

    input.setKbTransactionId(kbTransactionId.toString());

    ProcessorOutputDTO outputDTO = gatewayProcessor.voidPayment(input);
    final PaymentPluginStatus status = initialStatus(outputDTO);

    try {
      adyenRecord =
          this.adyenDao.addResponse(
              kbAccountId,
              kbPaymentId,
              kbTransactionId,
              TransactionType.VOID,
              null,
              null,
              status,
              outputDTO.getFirstPaymentReferenceId(),
              outputDTO,
              context.getTenantId());
    } catch (SQLException e) {
      logger.error("We encountered a database error ", e);
    }
    return new AdyenPaymentTransactionInfoPlugin(
        adyenRecord,
        kbPaymentId,
        kbTransactionId,
        TransactionType.VOID,
        null,
        null,
        status,
        outputDTO.getGatewayError(),
        outputDTO.getGatewayErrorCode(),
        outputDTO.getFirstPaymentReferenceId(),
        outputDTO.getSecondPaymentReferenceId(),
        DateTime.now(),
        DateTime.now(),
        null);
  }

  @Override
  public PaymentTransactionInfoPlugin creditPayment(
      final UUID kbAccountId,
      final UUID kbPaymentId,
      final UUID kbTransactionId,
      final UUID kbPaymentMethodId,
      final BigDecimal amount,
      final Currency currency,
      final Iterable<PluginProperty> properties,
      final CallContext context)
      throws PaymentPluginApiException {
    return AdyenPaymentTransactionInfoPlugin.unImplementedAPI(TransactionType.CREDIT);
  }

  @Override
  public PaymentTransactionInfoPlugin refundPayment(
      final UUID kbAccountId,
      final UUID kbPaymentId,
      final UUID kbTransactionId,
      final UUID kbPaymentMethodId,
      final BigDecimal amount,
      final Currency currency,
      final Iterable<PluginProperty> properties,
      final CallContext context)
      throws PaymentPluginApiException {
    logger.info("Refund Payment for account {}", kbAccountId);
    AdyenResponsesRecord adyenRecord = null;

    try {
      adyenRecord = this.adyenDao.getSuccessfulPurchaseResponse(kbPaymentId, context.getTenantId());
      if (this.refundValidations(adyenRecord, amount) != null) {
        return this.refundValidations(adyenRecord, amount);
      }

    } catch (SQLException e) {
      logger.error("[refundPayment]  but we encountered a database error", e);
      return AdyenPaymentTransactionInfoPlugin.cancelPaymentTransactionInfoPlugin(
          TransactionType.REFUND, "[refundPayment] but we encountered a database error");
    }

    final Map<String, String> mergedProperties = PluginProperties.toStringMap(properties);
    GatewayProcessor gatewayProcessor = getGatewayProcessor(context.getTenantId());

    ProcessorInputDTO input =
        gatewayProcessor.validateData(
            adyenConfigurationHandler, mergedProperties, kbPaymentMethodId, kbAccountId);
    input.setPspReference(adyenRecord.getPspReference());
    input.setAmount(amount);
    input.setKbTransactionId(kbTransactionId.toString());
    input.setCurrency(currency);
    ProcessorOutputDTO outputDTO = gatewayProcessor.refundPayment(input);
    final PaymentPluginStatus status = initialStatus(outputDTO);

    try {
      adyenRecord =
          this.adyenDao.addResponse(
              kbAccountId,
              kbPaymentId,
              kbTransactionId,
              TransactionType.REFUND,
              amount,
              currency,
              status,
              outputDTO.getFirstPaymentReferenceId(),
              outputDTO,
              context.getTenantId());
    } catch (SQLException e) {
      logger.error("We encountered a database error ", e);
    }
    return new AdyenPaymentTransactionInfoPlugin(
        adyenRecord,
        kbPaymentId,
        kbTransactionId,
        TransactionType.REFUND,
        amount,
        currency,
        status,
        outputDTO.getGatewayError(),
        outputDTO.getGatewayErrorCode(),
        outputDTO.getFirstPaymentReferenceId(),
        outputDTO.getSecondPaymentReferenceId(),
        DateTime.now(),
        DateTime.now(),
        null);
  }

  @Override
  public HostedPaymentPageFormDescriptor buildFormDescriptor(
      final UUID kbAccountId,
      final Iterable<PluginProperty> customFields,
      final Iterable<PluginProperty> properties,
      final CallContext context)
      throws PaymentPluginApiException {
    throw new PaymentPluginApiException(INTERNAL, "#buildFormDescriptor not implemented.");
  }

  /**
   * Processes an Adyen notification (webhook). The status of the response tells Adyen whether to
   * send the notification again (Adyen retries a notification that is not accepted for up to 30
   * days). See #153.
   *
   * <ul>
   *   <li>200 "[accepted]": the notification is processed, or a retry cannot help (the body is not
   *       a valid notification, or it is not about a payment made by Kill Bill)
   *   <li>401: the HMAC signature is missing or not valid
   *   <li>500: the notification could not be processed and a retry can succeed (no HMAC key
   *       configured, database or Kill Bill error, or no payment recorded yet for a merchant
   *       reference that is a Kill Bill transaction id)
   * </ul>
   *
   * <p>Every processed notification is stored in adyen_notifications. Only the result event of
   * the transaction (AUTHORISATION for a purchase, REFUND for a refund, CANCEL_OR_REFUND for a
   * void) updates its pspReference and status in adyen_responses. See #169.
   */
  @Override
  public GatewayNotification processNotification(
      final String notification,
      final Iterable<PluginProperty> properties,
      final CallContext context)
      throws PaymentPluginApiException {
    logger.info("Notification received");

    final NotificationRequestItem notificationItem;
    try {
      final NotificationRequest notificationRequest =
          new NotificationHandler().handleNotificationJson(notification);
      notificationItem = notificationRequest.getNotificationItems().get(0);
    } catch (final RuntimeException e) {
      // A retry would send the same body
      logger.error("Adyen notification ignored: the body is not a valid notification", e);
      return notificationAccepted();
    }
    if (notificationItem == null) {
      logger.error("Adyen notification ignored: the body is not a valid notification");
      return notificationAccepted();
    }

    final String eventCode = notificationItem.getEventCode();
    final String merchantReference = notificationItem.getMerchantReference();
    if (merchantReference == null || merchantReference.trim().isEmpty()) {
      logger.info("Adyen notification {} ignored: it has no merchantReference", eventCode);
      return notificationAccepted();
    }

    final AdyenResponsesRecord record;
    try {
      record = adyenDao.getResponseFromMerchantReference(merchantReference);
    } catch (final SQLException | RuntimeException e) {
      logger.error(
          "Adyen notification {} for merchantReference {} not processed, Adyen will send it again",
          eventCode,
          merchantReference,
          e);
      return notificationNotAccepted(HttpURLConnection.HTTP_INTERNAL_ERROR);
    }
    if (record == null) {
      if (isKillBillTransactionId(merchantReference)) {
        // Kill Bill sends its transaction id as reference: the payment may not be recorded yet
        logger.warn(
            "Adyen notification {} for merchantReference {}: no payment found, Adyen will send it"
                + " again",
            eventCode,
            merchantReference);
        return notificationNotAccepted(HttpURLConnection.HTTP_INTERNAL_ERROR);
      }
      logger.info(
          "Adyen notification {} for merchantReference {} ignored: not a payment made by Kill Bill",
          eventCode,
          merchantReference);
      return notificationAccepted();
    }

    final UUID kbTenantId = UUID.fromString(record.getKbTenantId());
    final String hmacKey;
    try {
      hmacKey = this.adyenConfigurationHandler.getConfigurable(kbTenantId).getHMACKey();
    } catch (final RuntimeException e) {
      logger.error(
          "Adyen notification {} for merchantReference {} not processed: the configuration of"
              + " tenant {} cannot be read, Adyen will send it again",
          eventCode,
          merchantReference,
          kbTenantId,
          e);
      return notificationNotAccepted(HttpURLConnection.HTTP_INTERNAL_ERROR);
    }
    if (hmacKey == null || hmacKey.trim().isEmpty()) {
      logger.error(
          "Adyen notification {} for merchantReference {} not processed: no HMAC key configured"
              + " for tenant {}, Adyen will send it again",
          eventCode,
          merchantReference,
          kbTenantId);
      return notificationNotAccepted(HttpURLConnection.HTTP_INTERNAL_ERROR);
    }

    final String hmacSignature =
        notificationItem.getAdditionalData() == null
            ? null
            : notificationItem.getAdditionalData().get(ApiConstants.AdditionalData.HMAC_SIGNATURE);
    if (hmacSignature == null || hmacSignature.isEmpty()) {
      logger.error(
          "Adyen notification {} for merchantReference {} not processed: it has no HMAC signature",
          eventCode,
          merchantReference);
      return notificationNotAccepted(HttpURLConnection.HTTP_UNAUTHORIZED);
    }

    final boolean validHmacSignature;
    try {
      validHmacSignature = new HMACValidator().validateHMAC(notificationItem, hmacKey);
    } catch (final IllegalArgumentException | SignatureException e) {
      logger.error(
          "Adyen notification {} for merchantReference {} not processed: the HMAC key of tenant {}"
              + " cannot be used (it must be the hexadecimal key from Adyen), Adyen will send it"
              + " again",
          eventCode,
          merchantReference,
          kbTenantId,
          e);
      return notificationNotAccepted(HttpURLConnection.HTTP_INTERNAL_ERROR);
    }
    if (!validHmacSignature) {
      logger.error(
          "Adyen notification {} for merchantReference {} not processed: the HMAC signature is not"
              + " valid for the HMAC key of tenant {}, Adyen will send it again",
          eventCode,
          merchantReference,
          kbTenantId);
      return notificationNotAccepted(HttpURLConnection.HTTP_UNAUTHORIZED);
    }

    final boolean resultEvent = isResultEvent(record.getTransactionType(), eventCode);
    final CallContext tempContext =
        new PluginCallContext(
            AdyenActivator.PLUGIN_NAME,
            clock.getUTCNow(),
            UUID.fromString(record.getKbAccountId()),
            kbTenantId);
    try {
      Payment payment =
          this.killbillAPI
              .getPaymentApi()
              .getPayment(
                  UUID.fromString(record.getKbPaymentId()), false, false, properties, tempContext);

      if (resultEvent) {
        ProcessorOutputDTO outputDTO = new ProcessorOutputDTO();
        outputDTO.setPspReferenceCode(notificationItem.getPspReference());
        if (notificationItem.isSuccess()) {
          outputDTO.setStatus(PaymentPluginStatus.PROCESSED);
        } else {
          outputDTO.setStatus(PaymentPluginStatus.ERROR);
        }
        this.adyenDao.updateResponse(
            UUID.fromString(record.getKbPaymentTransactionId()), outputDTO, kbTenantId);
      } else {
        logger.info(
            "Adyen notification {} for merchantReference {} stored: it is not the result of the {}"
                + " transaction, which keeps its pspReference and status",
            eventCode,
            merchantReference,
            record.getTransactionType());
      }
      this.adyenDao.addNotification(
          UUID.fromString(record.getKbAccountId()),
          UUID.fromString(record.getKbPaymentId()),
          UUID.fromString(record.getKbPaymentTransactionId()),
          notificationItem,
          kbTenantId);

      if (notificationItem.getAdditionalData().get(RECURRING_DATA) != null) {
        this.adyenDao.updateRecurringDetailsPaymentMethod(
            payment.getPaymentMethodId(),
            kbTenantId,
            notificationItem.getAdditionalData().get(RECURRING_DATA));
      }
    } catch (final Exception e) {
      // Processing the notification again is safe: the updates are repeated and
      // adyen_notifications accepts duplicate rows
      logger.error(
          "Adyen notification {} for merchantReference {} not processed, Adyen will send it again",
          eventCode,
          merchantReference,
          e);
      return notificationNotAccepted(HttpURLConnection.HTTP_INTERNAL_ERROR);
    }

    // The plugin tables are now up to date. On success, let Kill Bill core know right away
    // instead of waiting for the Janitor (by default 1 hour later). See #138.
    // Failures are left to the scheduled Janitor: it keeps the payment retry schedule of
    // invoice payments, which an API-initiated refresh would skip.
    if (resultEvent && notificationItem.isSuccess()) {
      refreshPaymentInKillBill(UUID.fromString(record.getKbPaymentId()), tempContext);
    }
    return notificationAccepted();
  }

  /**
   * Returns true when the event is the result of the transaction recorded in adyen_responses: only
   * this event updates the transaction's pspReference and status. Other events received for the
   * transaction (dispute, capture, ...) are only stored in adyen_notifications (#169).
   */
  @VisibleForTesting
  static boolean isResultEvent(final String transactionType, final String eventCode) {
    return eventCode != null
        && transactionType != null
        && eventCode.equals(RESULT_EVENT_CODES.get(transactionType));
  }

  /** Returns true when the merchant reference has the format of a Kill Bill transaction id. */
  @VisibleForTesting
  static boolean isKillBillTransactionId(final String merchantReference) {
    return merchantReference != null
        && KILL_BILL_TRANSACTION_ID.matcher(merchantReference.trim()).matches();
  }

  private static GatewayNotification notificationAccepted() {
    return new PluginGatewayNotification(NOTIFICATION_ACCEPTED);
  }

  private static GatewayNotification notificationNotAccepted(final int status) {
    return new PluginGatewayNotification(
        null,
        status,
        status == HttpURLConnection.HTTP_UNAUTHORIZED
            ? "[not accepted] invalid HMAC signature"
            : "[not accepted] notification not processed",
        Collections.emptyMap(),
        Collections.emptyList());
  }

  /**
   * Fetches the payment with plugin info, which runs the on-the-fly Janitor: Kill Bill core calls
   * {@link #getPaymentInfo} and moves the PENDING transaction to SUCCESS based on the status the
   * plugin has just recorded, then completes the invoice payment. A failure here is logged and not
   * rethrown: the webhook must still be acknowledged, and the scheduled Janitor remains the
   * fallback.
   */
  private void refreshPaymentInKillBill(final UUID kbPaymentId, final CallContext context) {
    try {
      this.killbillAPI
          .getPaymentApi()
          .getPayment(kbPaymentId, true, false, ImmutableList.<PluginProperty>of(), context);
    } catch (final Exception e) {
      logger.warn(
          "Unable to refresh paymentId='{}' in Kill Bill after the Adyen notification,"
              + " the Janitor will reconcile it later",
          kbPaymentId,
          e);
    }
  }

  @VisibleForTesting
  public String getShopperReference(
      final AdyenPaymentMethodsRecord paymentMethodRecord, final UUID kbAccountId) {
    final Map<String, String> data = getAdditionalDataMap(paymentMethodRecord.getAdditionalData());
    final Object shopperReference = data.get(SHOPPER_REFERENCE);
    final Object tokenAtCreation = data.get(RECURRING_DETAIL_REFERENCE);
    final String storedToken = getStoredToken(paymentMethodRecord);
    // Use the given reference only for the token it was given with; a token stored later by a
    // plugin-initiated payment is always stored under the Kill Bill account id.
    if (shopperReference != null
        && !shopperReference.toString().trim().isEmpty()
        && tokenAtCreation != null
        && tokenAtCreation.toString().trim().equals(storedToken)) {
      // Opaque key Adyen stored the token under: return it exactly as given (no trim).
      return shopperReference.toString();
    }
    return kbAccountId.toString();
  }

  // recurring_detail_reference is a char(36) column: PostgreSQL returns it right-padded with
  // spaces (MySQL strips them), so trim before sending it to Adyen or comparing it.
  private static String getStoredToken(final AdyenPaymentMethodsRecord paymentMethodRecord) {
    final String token = paymentMethodRecord.getRecurringDetailReference();
    return token == null ? null : token.trim();
  }

  public Map<String, String> getAdditionalDataMap(String additionalData) {
    if (additionalData == null) {
      return Collections.emptyMap();
    }
    try {
      return objectMapper.readValue(additionalData, Map.class);

    } catch (Exception e) {
      logger.error("", e);
    }
    return Collections.emptyMap();
  }

  public List<PluginProperty> mapToPluginPropertyList(Map<String, String> map) {
    List<PluginProperty> pluginList = new ArrayList<>();
    for (Map.Entry<String, String> entry : map.entrySet()) {
      String key = entry.getKey();
      String value = entry.getValue();

      pluginList.add(new PluginProperty(key, value, true));
    }
    return pluginList;
  }

  public PaymentTransactionInfoPlugin refundValidations(
      AdyenResponsesRecord adyenRecord, BigDecimal amount) {
    if (adyenRecord == null) {
      logger.error("[refundPayment] Purchase do not exists");
      return AdyenPaymentTransactionInfoPlugin.cancelPaymentTransactionInfoPlugin(
          TransactionType.REFUND, "Purchase do not exists");
    }

    if (adyenRecord.getAmount().compareTo(amount) < 0) {
      logger.error("[refundPayment] The refund amount is more than the transaction amount");
      return AdyenPaymentTransactionInfoPlugin.cancelPaymentTransactionInfoPlugin(
          TransactionType.REFUND, "The refund amount is more than the transaction amount");
    }
    if (BigDecimal.ZERO.compareTo(amount) == 0) {
      logger.error("[refundPayment] The refund amount can not be zero");
      return AdyenPaymentTransactionInfoPlugin.cancelPaymentTransactionInfoPlugin(
          TransactionType.REFUND, "The refund amount can not be zero");
    } else {
      return null;
    }
  }
}
