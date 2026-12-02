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

import java.util.HashMap;
import java.util.Map;
import org.killbill.billing.payment.plugin.api.PaymentPluginApiException;
import org.testng.Assert;
import org.testng.annotations.Test;

public class TestRecurringProcessingModelOverride {

  @Test(groups = "fast")
  public void testNotPassed() throws PaymentPluginApiException {
    Assert.assertNull(AdyenPaymentPluginApi.getRecurringProcessingModelOverride(properties(null)));
    Assert.assertNull(AdyenPaymentPluginApi.getRecurringProcessingModelOverride(properties(" ")));
  }

  @Test(groups = "fast")
  public void testPassed() throws PaymentPluginApiException {
    Assert.assertEquals(
        AdyenPaymentPluginApi.getRecurringProcessingModelOverride(
            properties("UnscheduledCardOnFile")),
        "UnscheduledCardOnFile");
    Assert.assertEquals(
        AdyenPaymentPluginApi.getRecurringProcessingModelOverride(properties(" subscription ")),
        "Subscription");
  }

  @Test(groups = "fast")
  public void testInvalid() {
    Assert.expectThrows(
        PaymentPluginApiException.class,
        () -> AdyenPaymentPluginApi.getRecurringProcessingModelOverride(properties("Weekly")));
    // CardOnFile is only allowed in the tenant setting: these payments are sent with ContAuth
    Assert.expectThrows(
        PaymentPluginApiException.class,
        () -> AdyenPaymentPluginApi.getRecurringProcessingModelOverride(properties("CardOnFile")));
    Assert.expectThrows(
        PaymentPluginApiException.class,
        () -> AdyenPaymentPluginApi.getRecurringProcessingModelOverride(properties("cardonfile")));
  }

  private static Map<String, String> properties(final String recurringProcessingModel) {
    final Map<String, String> properties = new HashMap<>();
    if (recurringProcessingModel != null) {
      properties.put(AdyenPaymentPluginApi.RECURRING_PROCESSING_MODEL, recurringProcessingModel);
    }
    return properties;
  }
}
