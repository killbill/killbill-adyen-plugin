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
import com.adyen.model.checkout.CreateCheckoutSessionRequest;
import com.adyen.model.checkout.DefaultPaymentMethodDetails;
import com.adyen.model.checkout.PaymentsRequest;
import java.math.BigDecimal;
import java.util.Properties;
import org.killbill.billing.catalog.api.Currency;
import org.killbill.billing.plugin.adyen.core.AdyenConfigProperties;
import org.testng.Assert;
import org.testng.SkipException;
import org.testng.annotations.Test;

public class TestAdyenSDKClientImpl {

  @Test(groups = "fast")
  public void testToAdyenAmountTwoDecimalCurrency() {
    // The scale of the Kill Bill amount must not change the value sent to Adyen
    assertAdyenAmount(Currency.CHF, "10", 1000L);
    assertAdyenAmount(Currency.CHF, "10.0", 1000L);
    assertAdyenAmount(Currency.CHF, "10.00", 1000L);
    assertAdyenAmount(Currency.CHF, "10.000000000", 1000L);
    assertAdyenAmount(Currency.CHF, "10.5", 1050L);
    assertAdyenAmount(Currency.CHF, "0.01", 1L);
    assertAdyenAmount(Currency.USD, "1.000000000", 100L);
  }

  @Test(groups = "fast")
  public void testToAdyenAmountZeroAndThreeDecimalCurrencies() {
    assertAdyenAmount(Currency.JPY, "100", 100L);
    assertAdyenAmount(Currency.JPY, "100.00", 100L);
    assertAdyenAmount(Currency.KWD, "1.5", 1500L);
    assertAdyenAmount(Currency.KWD, "1.234", 1234L);
  }

  @Test(groups = "fast")
  public void testToAdyenAmountCurrenciesWithFewerDecimalsInAdyen() {
    // Kill Bill keeps 2 decimals for IDR and CVE, Adyen uses 0: amounts are rounded HALF_UP
    assertAdyenAmount(Currency.IDR, "1000", 1000L);
    assertAdyenAmount(Currency.IDR, "1000.00", 1000L);
    assertAdyenAmount(Currency.IDR, "1000.50", 1001L);
    assertAdyenAmount(Currency.IDR, "1000.49", 1000L);
    assertAdyenAmount(Currency.CVE, "500.50", 501L);
  }

  @Test(groups = "fast")
  public void testToAdyenAmountRoundsExtraDecimalsHalfUp() {
    assertAdyenAmount(Currency.CHF, "10.005", 1001L);
    assertAdyenAmount(Currency.CHF, "10.004", 1000L);
    assertAdyenAmount(Currency.JPY, "100.5", 101L);
  }

  @Test(groups = "fast")
  public void testBuildClientTest() {
    Assert.assertFalse(configProperties("TEST", null).isLiveEndpointUrlPrefixMissing());
    final Client client = AdyenSDKClientImpl.buildClient(configProperties("TEST", null));
    Assert.assertEquals(client.getConfig().getEnvironment(), Environment.TEST);
    Assert.assertEquals(
        client.getConfig().getCheckoutEndpoint(), "https://checkout-test.adyen.com/checkout");
  }

  @Test(groups = "fast")
  public void testBuildClientLiveWithPrefix() {
    Assert.assertFalse(
        configProperties("LIVE", "1797a841fbb37ca7-AdyenDemo").isLiveEndpointUrlPrefixMissing());
    final Client client =
        AdyenSDKClientImpl.buildClient(configProperties("LIVE", " 1797a841fbb37ca7-AdyenDemo "));
    Assert.assertEquals(client.getConfig().getEnvironment(), Environment.LIVE);
    Assert.assertEquals(
        client.getConfig().getCheckoutEndpoint(),
        "https://1797a841fbb37ca7-AdyenDemo-checkout-live.adyenpayments.com/checkout");
  }

  @Test(groups = "fast")
  public void testBuildClientLiveWithoutPrefix() {
    if (System.getenv(AdyenConfigProperties.ADYEN_LIVE_ENDPOINT_URL_PREFIX) != null) {
      throw new SkipException(
          AdyenConfigProperties.ADYEN_LIVE_ENDPOINT_URL_PREFIX + " is set in the environment");
    }
    Assert.assertTrue(configProperties("LIVE", null).isLiveEndpointUrlPrefixMissing());
    Assert.assertTrue(configProperties("LIVE", "  ").isLiveEndpointUrlPrefixMissing());
    Assert.expectThrows(
        IllegalStateException.class,
        () -> AdyenSDKClientImpl.buildClient(configProperties("LIVE", null)));
    Assert.expectThrows(
        IllegalStateException.class,
        () -> AdyenSDKClientImpl.buildClient(configProperties("LIVE", "  ")));
  }

  @Test(groups = "fast")
  public void testRecurringProcessingModelDefault() {
    skipIfRecurringProcessingModelEnvironmentVariableSet();
    final AdyenConfigProperties config = recurringConfigProperties(null);
    Assert.assertEquals(config.getRecurringProcessingModel(), "Subscription");
    Assert.assertFalse(config.isRecurringProcessingModelInvalid());
    Assert.assertFalse(recurringConfigProperties("  ").isRecurringProcessingModelInvalid());

    final PaymentsRequest purchase = purchaseRequest(config);
    Assert.assertEquals(
        purchase.getRecurringProcessingModel(),
        PaymentsRequest.RecurringProcessingModelEnum.SUBSCRIPTION);
    Assert.assertEquals(
        purchase.getShopperInteraction(), PaymentsRequest.ShopperInteractionEnum.CONTAUTH);

    final CreateCheckoutSessionRequest session = sessionRequest(config, true);
    Assert.assertEquals(
        session.getRecurringProcessingModel(),
        CreateCheckoutSessionRequest.RecurringProcessingModelEnum.SUBSCRIPTION);
    Assert.assertEquals(
        session.getShopperInteraction(),
        CreateCheckoutSessionRequest.ShopperInteractionEnum.ECOMMERCE);
    Assert.assertEquals(session.getStorePaymentMethod(), Boolean.TRUE);
  }

  @Test(groups = "fast")
  public void testRecurringProcessingModelConfigured() {
    final AdyenConfigProperties unscheduled = recurringConfigProperties("UnscheduledCardOnFile");
    Assert.assertEquals(
        purchaseRequest(unscheduled).getRecurringProcessingModel(),
        PaymentsRequest.RecurringProcessingModelEnum.UNSCHEDULED_CARD_ON_FILE);
    Assert.assertEquals(
        sessionRequest(unscheduled, true).getRecurringProcessingModel(),
        CreateCheckoutSessionRequest.RecurringProcessingModelEnum.UNSCHEDULEDCARDONFILE);

    // Matched ignoring case and surrounding spaces
    final AdyenConfigProperties cardOnFile = recurringConfigProperties(" cardonfile ");
    Assert.assertEquals(cardOnFile.getRecurringProcessingModel(), "CardOnFile");
    Assert.assertEquals(
        purchaseRequest(cardOnFile).getRecurringProcessingModel(),
        PaymentsRequest.RecurringProcessingModelEnum.CARD_ON_FILE);
    Assert.assertEquals(
        purchaseRequest(cardOnFile).getShopperInteraction(),
        PaymentsRequest.ShopperInteractionEnum.CONTAUTH);
    Assert.assertEquals(
        sessionRequest(cardOnFile, true).getRecurringProcessingModel(),
        CreateCheckoutSessionRequest.RecurringProcessingModelEnum.CARDONFILE);
  }

  @Test(groups = "fast")
  public void testRecurringProcessingModelInvalid() {
    final AdyenConfigProperties config = recurringConfigProperties("Monthly");
    Assert.assertNull(config.getRecurringProcessingModel());
    Assert.assertTrue(config.isRecurringProcessingModelInvalid());
    Assert.expectThrows(IllegalStateException.class, () -> purchaseRequest(config));
    Assert.expectThrows(IllegalStateException.class, () -> sessionRequest(config, true));

    // A one-time payment does not store a token, so the model is not used
    final CreateCheckoutSessionRequest session = sessionRequest(config, false);
    Assert.assertNull(session.getRecurringProcessingModel());
    Assert.assertNull(session.getStorePaymentMethod());
  }

  @Test(groups = "fast")
  public void testRecurringProcessingModelOfThePayment() {
    // The model passed for the payment wins over the tenant setting
    final AdyenConfigProperties config = recurringConfigProperties("Subscription");
    Assert.assertEquals(
        purchaseRequest(config, "UnscheduledCardOnFile").getRecurringProcessingModel(),
        PaymentsRequest.RecurringProcessingModelEnum.UNSCHEDULED_CARD_ON_FILE);
    Assert.assertEquals(
        sessionRequest(config, true, "unscheduledcardonfile").getRecurringProcessingModel(),
        CreateCheckoutSessionRequest.RecurringProcessingModelEnum.UNSCHEDULEDCARDONFILE);

    // ... also when the tenant setting is not supported
    final AdyenConfigProperties invalidConfig = recurringConfigProperties("Monthly");
    Assert.assertEquals(
        purchaseRequest(invalidConfig, "Subscription").getRecurringProcessingModel(),
        PaymentsRequest.RecurringProcessingModelEnum.SUBSCRIPTION);

    Assert.expectThrows(IllegalArgumentException.class, () -> purchaseRequest(config, "Weekly"));
  }

  @Test(groups = "fast")
  public void testToRecurringProcessingModel() {
    Assert.assertEquals(
        AdyenConfigProperties.toRecurringProcessingModel("Subscription"), "Subscription");
    Assert.assertEquals(
        AdyenConfigProperties.toRecurringProcessingModel(" unscheduledcardonfile "),
        "UnscheduledCardOnFile");
    Assert.assertEquals(
        AdyenConfigProperties.toRecurringProcessingModel("CARDONFILE"), "CardOnFile");
    Assert.assertNull(AdyenConfigProperties.toRecurringProcessingModel("Monthly"));
    Assert.assertNull(AdyenConfigProperties.toRecurringProcessingModel(""));
    Assert.assertNull(AdyenConfigProperties.toRecurringProcessingModel(null));
  }

  @Test(groups = "fast")
  public void testPurchaseRequestSendsOnlyTheStoredToken() {
    // No payment method type: Adyen takes it from the token, so tokens of non-card payment
    // methods (e.g. TWINT) are not sent as a card (type=scheme)
    final PaymentsRequest purchase = purchaseRequest(recurringConfigProperties("Subscription"));
    Assert.assertTrue(purchase.getPaymentMethod() instanceof DefaultPaymentMethodDetails);
    final DefaultPaymentMethodDetails paymentMethod =
        (DefaultPaymentMethodDetails) purchase.getPaymentMethod();
    Assert.assertEquals(paymentMethod.getStoredPaymentMethodId(), "stored-token");
    Assert.assertNull(paymentMethod.getType());
  }

  private static void skipIfRecurringProcessingModelEnvironmentVariableSet() {
    if (System.getenv(AdyenConfigProperties.ADYEN_RECURRING_PROCESSING_MODEL) != null) {
      throw new SkipException(
          AdyenConfigProperties.ADYEN_RECURRING_PROCESSING_MODEL + " is set in the environment");
    }
  }

  @Test(groups = "fast")
  public void testRequestsCarryTheApplicationInfo() {
    final AdyenConfigProperties config = recurringConfigProperties(null);
    assertApplicationInfo(purchaseRequest(config).getApplicationInfo());
    assertApplicationInfo(sessionRequest(config, false).getApplicationInfo());
  }

  private static void assertApplicationInfo(final ApplicationInfo applicationInfo) {
    Assert.assertEquals(applicationInfo.getExternalPlatform().getName(), "Aviate");
    Assert.assertEquals(
        applicationInfo.getMerchantApplication().getName(), "Kill_Bill_Adyen_Plugin");
    Assert.assertEquals(applicationInfo.getMerchantApplication().getVersion(), "0.0.0-TEST");
    Assert.assertNotNull(applicationInfo.getAdyenLibrary());
  }

  @Test(groups = "fast")
  public void testPluginVersionWithoutPomProperties() {
    Assert.assertNull(AdyenSDKClientImpl.readPluginVersion("/missing/pom.properties"));
  }

  private static PaymentsRequest purchaseRequest(final AdyenConfigProperties config) {
    return purchaseRequest(config, null);
  }

  private static PaymentsRequest purchaseRequest(
      final AdyenConfigProperties config, final String recurringProcessingModel) {
    return AdyenSDKClientImpl.buildPurchaseRequest(
        config,
        Currency.CHF,
        new BigDecimal("10.00"),
        "kb-transaction-id",
        "kb-account-id",
        "stored-token",
        recurringProcessingModel);
  }

  private static CreateCheckoutSessionRequest sessionRequest(
      final AdyenConfigProperties config, final boolean isRecurrent) {
    return sessionRequest(config, isRecurrent, null);
  }

  private static CreateCheckoutSessionRequest sessionRequest(
      final AdyenConfigProperties config,
      final boolean isRecurrent,
      final String recurringProcessingModel) {
    return AdyenSDKClientImpl.buildCheckoutSessionRequest(
        config,
        Currency.CHF,
        new BigDecimal("10.00"),
        "kb-transaction-id",
        "kb-account-id",
        isRecurrent,
        recurringProcessingModel);
  }

  private static AdyenConfigProperties recurringConfigProperties(
      final String recurringProcessingModel) {
    final Properties properties = new Properties();
    properties.setProperty("org.killbill.billing.plugin.adyen.apiKey", "test_api_key");
    properties.setProperty("org.killbill.billing.plugin.adyen.merchantAccount", "TestMerchant");
    properties.setProperty("org.killbill.billing.plugin.adyen.returnUrl", "https://example.com");
    properties.setProperty("org.killbill.billing.plugin.adyen.captureDelayHours", "0");
    if (recurringProcessingModel != null) {
      properties.setProperty(
          "org.killbill.billing.plugin.adyen.recurringProcessingModel", recurringProcessingModel);
    }
    return new AdyenConfigProperties(properties, "CH");
  }

  private static AdyenConfigProperties configProperties(
      final String environment, final String liveEndpointUrlPrefix) {
    final Properties properties = new Properties();
    properties.setProperty("org.killbill.billing.plugin.adyen.apiKey", "test_api_key");
    properties.setProperty("org.killbill.billing.plugin.adyen.enviroment", environment);
    if (liveEndpointUrlPrefix != null) {
      properties.setProperty(
          "org.killbill.billing.plugin.adyen.liveEndpointUrlPrefix", liveEndpointUrlPrefix);
    }
    return new AdyenConfigProperties(properties, "CH");
  }

  private static void assertAdyenAmount(
      final Currency currency, final String kbAmount, final long expectedMinorUnits) {
    final Amount amount = AdyenSDKClientImpl.toAdyenAmount(currency, new BigDecimal(kbAmount));
    Assert.assertEquals(amount.getCurrency(), currency.name());
    Assert.assertEquals(amount.getValue(), Long.valueOf(expectedMinorUnits));
  }
}
