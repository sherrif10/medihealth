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

import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashSet;
import java.util.Set;

import org.apache.commons.lang3.StringUtils;
import org.openmrs.Encounter;
import org.openmrs.Order;
import org.openmrs.TestOrder;
import org.openmrs.User;
import org.openmrs.Visit;
import org.openmrs.annotation.Handler;
import org.openmrs.api.APIAuthenticationException;
import org.openmrs.api.context.Context;
import org.openmrs.api.handler.SaveHandler;
import org.openmrs.util.PrivilegeConstants;

/**
 * Who may order a laboratory test.
 * <ul>
 * <li>Clinical staff ({@link #ORDER_LAB_TESTS}) may order tests for any patient (MediHealth review,
 * 3 Dec 2026: "lab successfully ordered laboratory test which should not be").</li>
 * <li>Laboratory staff ({@link #ORDER_WALK_IN_LAB_TESTS}) may order tests only for a patient on a
 * walk-in lab visit, the visit the Laboratory app's "Add walk-in to queue" starts (testers, 9 Dec
 * 2026: "Lab cannot order test for walk in to queue, which defeats the purpose of having a walk in
 * to queue service"). The walk-in visit types are listed in the global property
 * {@link #GP_WALK_IN_VISIT_TYPES}.</li>
 * </ul>
 * Laboratory staff keep "Add Orders" because the lab app closes a test with a DISCONTINUE order
 * when the result is saved, so only NEW, REVISE and RENEW test orders are checked here;
 * discontinuing a test order is not affected. Superusers always pass. Same pattern as
 * {@link PrescribeDrugsSaveHandler} for drug orders.
 */
@Handler(supports = TestOrder.class)
public class OrderLabTestsSaveHandler implements SaveHandler<TestOrder> {
	
	public static final String ORDER_LAB_TESTS = "Order Lab Tests";
	
	public static final String ORDER_WALK_IN_LAB_TESTS = "Order Walk-In Lab Tests";
	
	/** Comma-separated uuids of the visit types that count as walk-in lab visits */
	public static final String GP_WALK_IN_VISIT_TYPES = "medihealth.walkInLab.visitTypes";
	
	/** "Walk-In Lab Visit", the visit type the Laboratory app starts for a walk-in patient */
	public static final String DEFAULT_WALK_IN_VISIT_TYPE = "d4db6f53-43d1-4716-b3da-8ba11bb34da5";
	
	public static final String MESSAGE_NOT_ALLOWED = "medihealth.orderLabTests.notAllowed";
	
	static final String DEFAULT_NOT_ALLOWED = "Only clinicians and nurses can order lab tests for this patient. "
	        + "The laboratory can order tests only for walk-in patients (Laboratory > Add walk-in to queue).";
	
	@Override
	public void handle(TestOrder order, User creator, Date dateCreated, String other) {
		if (order.getOrderId() != null || !needsOrderer(order.getAction())) {
			return;
		}
		if (Context.hasPrivilege(ORDER_LAB_TESTS)) {
			return;
		}
		if (Context.hasPrivilege(ORDER_WALK_IN_LAB_TESTS) && isWalkInVisit(visitOf(order), walkInVisitTypes())) {
			return;
		}
		throw new APIAuthenticationException(Context.getMessageSourceService().getMessage(MESSAGE_NOT_ALLOWED, null,
		    DEFAULT_NOT_ALLOWED, Context.getLocale()));
	}
	
	/**
	 * NEW / REVISE / RENEW start or change a test; DISCONTINUE (the lab closing it) does not.
	 * Self-contained on purpose.
	 */
	static boolean needsOrderer(Order.Action action) {
		return action == null || action == Order.Action.NEW || action == Order.Action.REVISE || action == Order.Action.RENEW;
	}
	
	static Visit visitOf(Order order) {
		Encounter encounter = order.getEncounter();
		return encounter == null ? null : encounter.getVisit();
	}
	
	/**
	 * @return true if the visit's type is one of the walk-in lab visit types
	 */
	static boolean isWalkInVisit(Visit visit, Set<String> walkInVisitTypeUuids) {
		return visit != null && visit.getVisitType() != null
		        && walkInVisitTypeUuids.contains(visit.getVisitType().getUuid());
	}
	
	static Set<String> walkInVisitTypes() {
		String value;
		try {
			Context.addProxyPrivilege(PrivilegeConstants.GET_GLOBAL_PROPERTIES);
			value = Context.getAdministrationService().getGlobalProperty(GP_WALK_IN_VISIT_TYPES, DEFAULT_WALK_IN_VISIT_TYPE);
		}
		finally {
			Context.removeProxyPrivilege(PrivilegeConstants.GET_GLOBAL_PROPERTIES);
		}
		return parseUuids(value);
	}
	
	static Set<String> parseUuids(String value) {
		if (StringUtils.isBlank(value)) {
			return Collections.emptySet();
		}
		Set<String> uuids = new LinkedHashSet<String>();
		for (String uuid : value.split(",")) {
			if (StringUtils.isNotBlank(uuid)) {
				uuids.add(uuid.trim());
			}
		}
		return uuids;
	}
}
