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

import org.testng.Assert;
import org.testng.annotations.Test;

/** Only the result event of a transaction updates its pspReference and status (#169). */
public class TestNotificationResultEvent {

  @Test(groups = "fast")
  public void testResultEvents() {
    Assert.assertTrue(AdyenPaymentPluginApi.isResultEvent("PURCHASE", "AUTHORISATION"));
    Assert.assertTrue(AdyenPaymentPluginApi.isResultEvent("REFUND", "REFUND"));
    Assert.assertTrue(AdyenPaymentPluginApi.isResultEvent("VOID", "CANCEL_OR_REFUND"));
  }

  @Test(groups = "fast")
  public void testOtherEventsOfAPurchase() {
    for (final String eventCode :
        new String[] {
          "NOTIFICATION_OF_CHARGEBACK",
          "CHARGEBACK",
          "CHARGEBACK_REVERSED",
          "SECOND_CHARGEBACK",
          "CAPTURE",
          "CAPTURE_FAILED",
          "OFFER_CLOSED",
          "REFUND",
          "CANCEL_OR_REFUND"
        }) {
      Assert.assertFalse(AdyenPaymentPluginApi.isResultEvent("PURCHASE", eventCode), eventCode);
    }
  }

  @Test(groups = "fast")
  public void testOtherEventsOfARefundOrVoid() {
    for (final String eventCode :
        new String[] {"REFUND_FAILED", "REFUNDED_REVERSED", "AUTHORISATION", "CHARGEBACK"}) {
      Assert.assertFalse(AdyenPaymentPluginApi.isResultEvent("REFUND", eventCode), eventCode);
    }
    for (final String eventCode : new String[] {"CANCELLATION", "REFUND", "AUTHORISATION"}) {
      Assert.assertFalse(AdyenPaymentPluginApi.isResultEvent("VOID", eventCode), eventCode);
    }
  }

  @Test(groups = "fast")
  public void testMissingValues() {
    Assert.assertFalse(AdyenPaymentPluginApi.isResultEvent("PURCHASE", null));
    Assert.assertFalse(AdyenPaymentPluginApi.isResultEvent(null, "AUTHORISATION"));
    Assert.assertFalse(AdyenPaymentPluginApi.isResultEvent("AUTHORIZE", "AUTHORISATION"));
  }
}
