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

package org.killbill.billing.plugin.adyen.core;

import com.adyen.enums.Environment;
import java.util.List;
import java.util.Map;
import java.util.Properties;

public class AdyenConfigProperties {

  private static final String PROPERTY_PREFIX = "org.killbill.billing.plugin.adyen.";

  public static final String ADYEN_API_KEY = "ADYEN_API_KEY";
  public static final String ADYEN_RETURN_URL = "ADYEN_RETURN_URL";
  public static final String ADYEN_HMAC_KEY = "ADYEN_HMAC_KEY";
  public static final String ADYEN_MERCHANT_ACCOUNT = "ADYEN_MERCHANT_ACCOUNT";
  public static final String ADYEN_ENVIROMENT = "ADYEN_ENVIROMENT";
  public static final String ADYEN_CAPTURE_DELAY_HOURS = "ADYEN_CAPTURE_DELAY_HOURS";
  public static final String ADYEN_KB_USERNAME = "ADYEN_KB_USERNAME";
  public static final String ADYEN_KB_PASSWORD = "ADYEN_KB_PASSWORD";
  public static final String ADYEN_LIVE_ENDPOINT_URL_PREFIX = "ADYEN_LIVE_ENDPOINT_URL_PREFIX";
  public static final String LIVE_ENDPOINT_URL_PREFIX_MISSING =
      "The Adyen LIVE environment requires a live endpoint URL prefix: set"
          + " org.killbill.billing.plugin.adyen.liveEndpointUrlPrefix"
          + " (or the ADYEN_LIVE_ENDPOINT_URL_PREFIX environment variable)";
  public static final String ADYEN_RECURRING_PROCESSING_MODEL = "ADYEN_RECURRING_PROCESSING_MODEL";
  public static final String ADYEN_INVOICE_PAYMENT_ENABLED = "ADYEN_INVOICE_PAYMENT_ENABLED";

  /** Adyen recurringProcessingModel values supported for payments with a stored token. */
  private static final List<String> RECURRING_PROCESSING_MODELS =
      List.of("Subscription", "UnscheduledCardOnFile", "CardOnFile");

  /** The supported recurringProcessingModel values, for error messages. */
  public static final String SUPPORTED_RECURRING_PROCESSING_MODELS =
      RECURRING_PROCESSING_MODELS.toString();

  public static final String DEFAULT_RECURRING_PROCESSING_MODEL = "Subscription";
  public static final String RECURRING_PROCESSING_MODEL_INVALID =
      "Invalid org.killbill.billing.plugin.adyen.recurringProcessingModel"
          + " (or ADYEN_RECURRING_PROCESSING_MODEL environment variable): use one of "
          + SUPPORTED_RECURRING_PROCESSING_MODELS;

  private final String region;

  private String apiKey;
  private String merchantAccount;
  private String returnUrl;
  private String hcmaKey;
  private String captureDelayHours;
  private String enviroment;
  private String liveEndpointUrlPrefix;
  private String recurringProcessingModel;
  private String invoicePaymentEnabled;

  private String username;

  private String password;

  public AdyenConfigProperties(final Properties properties, final String region) {
    this.region = region;

    this.apiKey = properties.getProperty(PROPERTY_PREFIX + "apiKey");
    this.merchantAccount = properties.getProperty(PROPERTY_PREFIX + "merchantAccount");
    this.returnUrl = properties.getProperty(PROPERTY_PREFIX + "returnUrl");
    this.hcmaKey = properties.getProperty(PROPERTY_PREFIX + "hcmaKey");
    this.captureDelayHours = properties.getProperty(PROPERTY_PREFIX + "captureDelayHours");
    this.enviroment = properties.getProperty(PROPERTY_PREFIX + "enviroment");
    this.liveEndpointUrlPrefix = properties.getProperty(PROPERTY_PREFIX + "liveEndpointUrlPrefix");
    this.recurringProcessingModel =
        properties.getProperty(PROPERTY_PREFIX + "recurringProcessingModel");
    this.invoicePaymentEnabled = properties.getProperty(PROPERTY_PREFIX + "invoicePaymentEnabled");
    this.username = properties.getProperty(PROPERTY_PREFIX + "username");
    this.password = properties.getProperty(PROPERTY_PREFIX + "password");
  }

  public String getRegion() {

    return region;
  }

  public String getApiKey() {
    if (apiKey == null || apiKey.isEmpty()) {
      return getClient(ADYEN_API_KEY, null);
    }
    return apiKey;
  }

  public String getHMACKey() {
    if (hcmaKey == null || hcmaKey.isEmpty()) {
      return getClient(ADYEN_HMAC_KEY, null);
    }
    return hcmaKey;
  }

  public String getMerchantAccount() {
    if (merchantAccount == null || merchantAccount.isEmpty()) {
      return getClient(ADYEN_MERCHANT_ACCOUNT, null);
    }

    return merchantAccount;
  }

  public String getReturnUrl() {
    if (returnUrl == null || returnUrl.isEmpty()) {
      return getClient(ADYEN_RETURN_URL, null);
    }

    return returnUrl;
  }

  public String getUsername() {
    if (username == null || username.isEmpty()) {
      return getClient(ADYEN_KB_USERNAME, null);
    }

    return username;
  }

  public String getPassword() {
    if (password == null || password.isEmpty()) {
      return getClient(ADYEN_KB_PASSWORD, null);
    }

    return password;
  }

  public String getCaptureDelayHours() {
    if (captureDelayHours == null || captureDelayHours.isEmpty()) {
      return getClient(ADYEN_CAPTURE_DELAY_HOURS, null);
    }

    return captureDelayHours;
  }

  public String getEnviroment() {
    if (enviroment == null || enviroment.isEmpty()) {
      return getClient(ADYEN_ENVIROMENT, "TEST");
    }

    return enviroment;
  }

  /** Returns the trimmed live endpoint URL prefix, or null when it is not set (or blank). */
  public String getLiveEndpointUrlPrefix() {
    String prefix = liveEndpointUrlPrefix;
    if (prefix == null || prefix.trim().isEmpty()) {
      prefix = getClient(ADYEN_LIVE_ENDPOINT_URL_PREFIX, null);
    }

    return prefix == null || prefix.trim().isEmpty() ? null : prefix.trim();
  }

  /**
   * Returns true when the LIVE environment is configured without a live endpoint URL prefix: in
   * that case no call to Adyen can be made.
   */
  public boolean isLiveEndpointUrlPrefixMissing() {
    return Environment.LIVE.name().equals(getEnviroment()) && getLiveEndpointUrlPrefix() == null;
  }

  /**
   * Returns the Adyen recurringProcessingModel used when a token is stored and for payments with
   * a stored token: Subscription, UnscheduledCardOnFile or CardOnFile (the configured value is
   * matched ignoring case), {@link #DEFAULT_RECURRING_PROCESSING_MODEL} when it is not set, or
   * null when the configured value is not supported.
   */
  public String getRecurringProcessingModel() {
    String model = recurringProcessingModel;
    if (model == null || model.trim().isEmpty()) {
      model = getClient(ADYEN_RECURRING_PROCESSING_MODEL, null);
    }
    if (model == null || model.trim().isEmpty()) {
      return DEFAULT_RECURRING_PROCESSING_MODEL;
    }

    return toRecurringProcessingModel(model);
  }

  /**
   * Returns the supported recurringProcessingModel matching the given value (ignoring case and
   * surrounding spaces), or null when the value is null or not supported.
   */
  public static String toRecurringProcessingModel(final String value) {
    if (value == null) {
      return null;
    }

    for (final String supportedModel : RECURRING_PROCESSING_MODELS) {
      if (supportedModel.equalsIgnoreCase(value.trim())) {
        return supportedModel;
      }
    }
    return null;
  }

  /** Returns true when the configured recurringProcessingModel is not a supported value. */
  public boolean isRecurringProcessingModelInvalid() {
    return getRecurringProcessingModel() == null;
  }

  /**
   * Returns true when a chargeback of a payment linked to an invoice also updates the invoice
   * (Kill Bill records it with the invoice payment control plugin). False by default: chargebacks
   * are recorded on the payment only.
   */
  public boolean isInvoicePaymentEnabled() {
    String value = invoicePaymentEnabled;
    if (value == null || value.trim().isEmpty()) {
      value = getClient(ADYEN_INVOICE_PAYMENT_ENABLED, null);
    }

    return value != null && Boolean.parseBoolean(value.trim());
  }

  private String getClient(String envKey, String defaultValue) {
    Map<String, String> env = System.getenv();

    String value = env.get(envKey);

    if (value == null || value.isEmpty()) {
      return defaultValue;
    }

    return value;
  }
}
