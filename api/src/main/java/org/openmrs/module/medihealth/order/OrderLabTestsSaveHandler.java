/**
 * This Source Code Form is subject to the terms of the Mozilla Public License,
 * v. 2.0. If a copy of the MPL was not distributed with this file, You can
 * obtain one at http://mozilla.org/MPL/2.0/. OpenMRS is also distributed under
 * the terms of the Healthcare Disclaimer located at http://openmrs.org/license.
 *
 * Copyright (C) OpenMRS Inc. OpenMRS is a registered trademark and the OpenMRS
 * graphic logo is a trademark of OpenMRS Inc.
 */
package org.openmrs.module.medihealth.order;

import java.util.Date;

import org.openmrs.Order;
import org.openmrs.TestOrder;
import org.openmrs.User;
import org.openmrs.annotation.Handler;
import org.openmrs.api.APIAuthenticationException;
import org.openmrs.api.context.Context;
import org.openmrs.api.handler.SaveHandler;

/**
 * Only clinical staff may order a laboratory test (MediHealth review, 3 Dec 2026: "lab successfully
 * ordered laboratory test which should not be").
 * <p>
 * Laboratory staff keep "Add Orders" because the lab app closes a test with a DISCONTINUE order
 * when the result is saved. A NEW, REVISE or RENEW test order therefore also needs
 * {@link #ORDER_LAB_TESTS}, which the clinical roles have and the laboratory roles do not;
 * discontinuing a test order is not affected. Superusers always pass. Same pattern as
 * {@link PrescribeDrugsSaveHandler} for drug orders.
 */
@Handler(supports = TestOrder.class)
public class OrderLabTestsSaveHandler implements SaveHandler<TestOrder> {
	
	public static final String ORDER_LAB_TESTS = "Order Lab Tests";
	
	@Override
	public void handle(TestOrder order, User creator, Date dateCreated, String other) {
		if (order.getOrderId() != null || !needsOrderer(order.getAction())) {
			return;
		}
		if (!Context.hasPrivilege(ORDER_LAB_TESTS)) {
			throw new APIAuthenticationException("Privileges required: " + ORDER_LAB_TESTS);
		}
	}
	
	/**
	 * NEW / REVISE / RENEW start or change a test; DISCONTINUE (the lab closing it) does not.
	 * Self-contained on purpose.
	 */
	static boolean needsOrderer(Order.Action action) {
		return action == null || action == Order.Action.NEW || action == Order.Action.REVISE || action == Order.Action.RENEW;
	}
}
