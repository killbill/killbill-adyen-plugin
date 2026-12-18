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
package org.killbill.billing.plugin.adyen.client;

import com.adyen.Client;
import com.adyen.enums.Environment;
import com.adyen.model.Amount;
import com.adyen.model.applicationinfo.ApplicationInfo;
import com.adyen.model.applicationinfo.CommonField;
import com.adyen.model.applicationinfo.ExternalPlatform;
import com.adyen.model.checkout.CreateCheckoutSessionRequest;
import com.adyen.model.checkout.CreateCheckoutSessionRequest.RecurringProcessingModelEnum;
import com.adyen.model.checkout.CreateCheckoutSessionRequest.ShopperInteractionEnum;
import com.adyen.model.checkout.CreateCheckoutSessionResponse;
import com.adyen.model.checkout.CreatePaymentRefundRequest;
import com.adyen.model.checkout.CreatePaymentReversalRequest;
import com.adyen.model.checkout.DefaultPaymentMethodDetails;
import com.adyen.model.checkout.PaymentRefundResource;
import com.adyen.model.checkout.PaymentReversalResource;
import com.adyen.model.checkout.PaymentsRequest;
import com.adyen.model.checkout.PaymentsResponse;
import com.adyen.service.Checkout;
import com.adyen.service.exception.ApiException;
import com.adyen.util.Util;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.util.Properties;
import org.killbill.billing.catalog.api.Currency;
import org.killbill.billing.plugin.adyen.core.AdyenConfigProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class AdyenSDKClientImpl implements AdyenSDKClient {

  private static final Logger logger = LoggerFactory.getLogger(AdyenSDKClientImpl.class);
  private static final String PLUGIN_VERSION =
      readPluginVersion(
          "/META-INF/maven/org.kill-bill.billing.plugin.java/adyen-plugin/pom.properties");

  private final AdyenConfigProperties adyenConfigProperties;
  private final Checkout checkout;

  public AdyenSDKClientImpl(AdyenConfigProperties adyenConfigProperties) {
    this.adyenConfigProperties = adyenConfigProperties;
    this.checkout = new Checkout(buildClient(adyenConfigProperties));
  }

  /**
   * Builds the Adyen client for the configured environment. LIVE requires the merchant-specific
   * live endpoint URL prefix (Customer Area, Developers > API URLs): without it, the Adyen SDK has
   * no Checkout endpoint for LIVE.
   */
  static Client buildClient(final AdyenConfigProperties adyenConfigProperties) {
    final Environment environment = Environment.valueOf(adyenConfigProperties.getEnviroment());
    if (Environment.LIVE.equals(environment)) {
      final String liveEndpointUrlPrefix = adyenConfigProperties.getLiveEndpointUrlPrefix();
      if (liveEndpointUrlPrefix == null) {
        throw new IllegalStateException(AdyenConfigProperties.LIVE_ENDPOINT_URL_PREFIX_MISSING);
      }
      return new Client(adyenConfigProperties.getApiKey(), environment, liveEndpointUrlPrefix);
    }
    return new Client(adyenConfigProperties.getApiKey(), environment);
  }

  @Override
  public CreateCheckoutSessionResponse checkoutsessions(
      Currency currency,
      BigDecimal kbAmount,
      String kbTransactionId,
      String kbAccountId,
      boolean isRecurrent,
      String recurringProcessingModel)
      throws IOException, ApiException {

    return checkout.sessions(
        buildCheckoutSessionRequest(
            adyenConfigProperties,
            currency,
            kbAmount,
            kbTransactionId,
            kbAccountId,
            isRecurrent,
            recurringProcessingModel));
  }

  /**
   * Builds the /sessions request. When the payment method is stored (recurring), the token is
   * created for the given recurring processing model (the tenant setting when null), with the
   * shopper present (Ecommerce).
   */
  static CreateCheckoutSessionRequest buildCheckoutSessionRequest(
      final AdyenConfigProperties adyenConfigProperties,
      final Currency currency,
      final BigDecimal kbAmount,
      final String kbTransactionId,
      final String kbAccountId,
      final boolean isRecurrent,
      final String recurringProcessingModel) {
    Amount amount = toAdyenAmount(currency, kbAmount);
    CreateCheckoutSessionRequest checkoutSession = new CreateCheckoutSessionRequest();
    checkoutSession.setApplicationInfo(buildApplicationInfo());
    checkoutSession.merchantAccount(adyenConfigProperties.getMerchantAccount());
    checkoutSession.setChannel(CreateCheckoutSessionRequest.ChannelEnum.WEB);
    checkoutSession.setReference(kbTransactionId);
    checkoutSession.setReturnUrl(adyenConfigProperties.getReturnUrl());
    checkoutSession.setAmount(amount);
    checkoutSession.setCountryCode(adyenConfigProperties.getRegion());
    checkoutSession.setCaptureDelayHours(
        Integer.valueOf(adyenConfigProperties.getCaptureDelayHours()));
    checkoutSession.setShopperReference(kbAccountId);
    if (isRecurrent) {
      checkoutSession.setRecurringProcessingModel(
          RecurringProcessingModelEnum.fromValue(
              resolveRecurringProcessingModel(adyenConfigProperties, recurringProcessingModel)));
      checkoutSession.shopperInteraction(ShopperInteractionEnum.ECOMMERCE);
      checkoutSession.storePaymentMethod(true);
    }

    return checkoutSession;
  }

  static ApplicationInfo buildApplicationInfo() {
    final ExternalPlatform externalPlatform = new ExternalPlatform();
    externalPlatform.setName("Aviate");

    final ApplicationInfo applicationInfo = new ApplicationInfo();
    applicationInfo.setExternalPlatform(externalPlatform);
    applicationInfo.setMerchantApplication(
        new CommonField().name("Kill_Bill_Adyen_Plugin").version(PLUGIN_VERSION));
    return applicationInfo;
  }

  static String readPluginVersion(final String pomPropertiesPath) {
    try (InputStream pomProperties =
        AdyenSDKClientImpl.class.getResourceAsStream(pomPropertiesPath)) {
      if (pomProperties == null) {
        logger.warn(
            "{} not found: applicationInfo is sent without the plugin version", pomPropertiesPath);
        return null;
      }
      final Properties properties = new Properties();
      properties.load(pomProperties);
      return properties.getProperty("version");
    } catch (final IOException e) {
      logger.warn(
          "{} not readable: applicationInfo is sent without the plugin version",
          pomPropertiesPath,
          e);
      return null;
    }
  }

  @Override
  public PaymentReversalResource reversal(String transactionId, String paymentPspReference)
      throws IOException, ApiException {

    CreatePaymentReversalRequest paymentReversalRequest = new CreatePaymentReversalRequest();

    paymentReversalRequest.setMerchantAccount(adyenConfigProperties.getMerchantAccount());
    paymentReversalRequest.setReference(transactionId);

    return checkout.paymentsReversals(paymentPspReference, paymentReversalRequest);
  }

  public PaymentRefundResource refund(
      Currency currency, BigDecimal kbAmount, String transactionId, String paymentPspReference)
      throws IOException, ApiException {

    CreatePaymentRefundRequest paymentRefundRequest = new CreatePaymentRefundRequest();
    Amount amount = toAdyenAmount(currency, kbAmount);
    paymentRefundRequest.setAmount(amount);
    paymentRefundRequest.setMerchantAccount(adyenConfigProperties.getMerchantAccount());
    paymentRefundRequest.setReference(transactionId);
    return checkout.paymentsRefunds(paymentPspReference, paymentRefundRequest);
  }

  @Override
  public PaymentsResponse purchase(
      Currency currency,
      BigDecimal kbAmount,
      String transactionId,
      String kbAccountId,
      String recurringDetailReference,
      String recurringProcessingModel)
      throws IOException, ApiException {
    return checkout.payments(
        buildPurchaseRequest(
            adyenConfigProperties,
            currency,
            kbAmount,
            transactionId,
            kbAccountId,
            recurringDetailReference,
            recurringProcessingModel));
  }

  /**
   * Builds the /payments request for a payment with a stored token, started by Kill Bill without
   * the shopper (ContAuth), with the given recurring processing model (the tenant setting when
   * null).
   */
  static PaymentsRequest buildPurchaseRequest(
      final AdyenConfigProperties adyenConfigProperties,
      final Currency currency,
      final BigDecimal kbAmount,
      final String transactionId,
      final String kbAccountId,
      final String recurringDetailReference,
      final String recurringProcessingModel) {
    PaymentsRequest paymentsRequest = new PaymentsRequest();
    paymentsRequest.setApplicationInfo(buildApplicationInfo());
    Amount amount = toAdyenAmount(currency, kbAmount);
    paymentsRequest.setAmount(amount);
    paymentsRequest.setReference(transactionId);

    paymentsRequest.setShopperReference(kbAccountId);
    paymentsRequest.setReturnUrl(adyenConfigProperties.getReturnUrl());
    paymentsRequest.setMerchantAccount(adyenConfigProperties.getMerchantAccount());
    paymentsRequest.setShopperInteraction(PaymentsRequest.ShopperInteractionEnum.CONTAUTH);
    paymentsRequest.setRecurringProcessingModel(
        toPaymentsRecurringProcessingModel(
            resolveRecurringProcessingModel(adyenConfigProperties, recurringProcessingModel)));
    // Send only the stored token: Adyen takes the payment method (card, TWINT, ...) from the
    // token. addOneClickData would also send type=scheme (card), which Adyen refuses for a token
    // of another payment method.
    paymentsRequest.setPaymentMethod(
        new DefaultPaymentMethodDetails().storedPaymentMethodId(recurringDetailReference));

    paymentsRequest.setCaptureDelayHours(
        Integer.valueOf(adyenConfigProperties.getCaptureDelayHours()));

    return paymentsRequest;
  }

  /** Returns the model passed for this payment when there is one, the tenant setting otherwise. */
  private static String resolveRecurringProcessingModel(
      final AdyenConfigProperties adyenConfigProperties, final String paymentModel) {
    if (paymentModel != null) {
      final String model = AdyenConfigProperties.toRecurringProcessingModel(paymentModel);
      if (model == null) {
        throw new IllegalArgumentException(
            "Invalid recurringProcessingModel '"
                + paymentModel
                + "': use one of "
                + AdyenConfigProperties.SUPPORTED_RECURRING_PROCESSING_MODELS);
      }
      return model;
    }

    final String model = adyenConfigProperties.getRecurringProcessingModel();
    if (model == null) {
      throw new IllegalStateException(AdyenConfigProperties.RECURRING_PROCESSING_MODEL_INVALID);
    }
    return model;
  }

  private static PaymentsRequest.RecurringProcessingModelEnum toPaymentsRecurringProcessingModel(
      final String model) {
    // PaymentsRequest.RecurringProcessingModelEnum has no fromValue in this SDK version
    for (final PaymentsRequest.RecurringProcessingModelEnum value :
        PaymentsRequest.RecurringProcessingModelEnum.values()) {
      if (value.toString().equals(model)) {
        return value;
      }
    }
    throw new IllegalStateException(AdyenConfigProperties.RECURRING_PROCESSING_MODEL_INVALID);
  }

  /**
   * Converts a Kill Bill amount to an Adyen amount in minor units, using the number of decimals
   * Adyen expects for the currency (2 for CHF, 0 for JPY, 3 for KWD, ...), see
   * https://docs.adyen.com/development-resources/currency-codes. The result does not depend on the
   * scale of the Kill Bill amount (10, 10.0 and 10.00 CHF all give 1000); extra decimals are
   * rounded HALF_UP.
   */
  static Amount toAdyenAmount(final Currency currency, final BigDecimal kbAmount) {
    return Util.createAmount(kbAmount, currency.name());
  }
}
