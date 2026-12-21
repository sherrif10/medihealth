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

import org.openmrs.DrugOrder;
import org.openmrs.Order;
import org.openmrs.User;
import org.openmrs.annotation.Handler;
import org.openmrs.api.APIAuthenticationException;
import org.openmrs.api.context.Context;
import org.openmrs.api.handler.SaveHandler;

/**
 * Only prescribers may start, change or renew a drug order.
 * <p>
 * OpenMRS has one "Add Orders" privilege for every kind of order, and laboratory staff need it: the
 * lab app closes a test with a DISCONTINUE order when results are saved, and the lab orders tests
 * for walk-in patients. Without this check a lab login could also prescribe drugs. A NEW, REVISE or
 * RENEW drug order therefore also needs {@link #PRESCRIBE_DRUGS}; discontinuing a drug order and
 * all test orders are not affected. Superusers always pass.
 */
@Handler(supports = DrugOrder.class)
public class PrescribeDrugsSaveHandler implements SaveHandler<DrugOrder> {
	
	public static final String PRESCRIBE_DRUGS = "Prescribe Drugs";
	
	public static final String MESSAGE_NOT_ALLOWED = "medihealth.prescribeDrugs.notAllowed";
	
	static final String DEFAULT_NOT_ALLOWED = "Only clinicians and nurses can prescribe medicines.";
	
	@Override
	public void handle(DrugOrder order, User creator, Date dateCreated, String other) {
		if (order.getOrderId() != null || !needsPrescriber(order.getAction())) {
			return;
		}
		if (!Context.hasPrivilege(PRESCRIBE_DRUGS)) {
			throw new APIAuthenticationException(Context.getMessageSourceService().getMessage(MESSAGE_NOT_ALLOWED, null,
			    DEFAULT_NOT_ALLOWED, Context.getLocale()));
		}
	}
	
	static boolean needsPrescriber(Order.Action action) {
		return action == null || action == Order.Action.NEW || action == Order.Action.REVISE || action == Order.Action.RENEW;
	}
}
