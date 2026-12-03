/**
 * This Source Code Form is subject to the terms of the Mozilla Public License,
 * v. 2.0. If a copy of the MPL was not distributed with this file, You can
 * obtain one at http://mozilla.org/MPL/2.0/. OpenMRS is also distributed under
 * the terms of the Healthcare Disclaimer located at http://openmrs.org/license.
 *
 * Copyright (C) OpenMRS Inc. OpenMRS is a registered trademark and the OpenMRS
 * graphic logo is a trademark of OpenMRS Inc.
 */
package org.openmrs.module.medihealth.web.controller;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.openmrs.Location;
import org.openmrs.User;
import org.openmrs.api.APIAuthenticationException;
import org.openmrs.api.context.Context;
import org.openmrs.module.medihealth.staff.StaffAccounts;
import org.openmrs.module.webservices.rest.web.RestConstants;
import org.openmrs.module.webservices.rest.web.v1_0.controller.BaseRestController;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RequestParam;

/**
 * MediHealth (2026-12-01): /ws/rest/v1/medihealth/staff - individual staff accounts (see
 * {@link StaffAccounts}). Temporary passwords are returned once, to the person issuing them, and
 * are never stored or logged.
 */
@Controller
@RequestMapping(value = "/rest/" + RestConstants.VERSION_1 + "/medihealth/staff")
public class StaffAccountsRestController extends BaseRestController {
	
	interface Call {
		
		Object run();
	}
	
	private ResponseEntity<Object> answer(Call call) {
		if (!Context.isAuthenticated()) {
			return error(HttpStatus.UNAUTHORIZED, "Please log in");
		}
		try {
			return new ResponseEntity<Object>(call.run(), HttpStatus.OK);
		}
		catch (APIAuthenticationException e) {
			return error(HttpStatus.FORBIDDEN, e.getMessage());
		}
		catch (IllegalArgumentException e) {
			return error(HttpStatus.BAD_REQUEST, e.getMessage());
		}
		catch (RuntimeException e) {
			Throwable root = e;
			while (root.getCause() != null && root.getCause() != root) {
				root = root.getCause();
			}
			return error(HttpStatus.BAD_REQUEST, root.getMessage() != null ? root.getMessage() : e.toString());
		}
	}
	
	private static ResponseEntity<Object> error(HttpStatus status, String message) {
		Map<String, Object> e = new LinkedHashMap<String, Object>();
		e.put("message", message);
		Map<String, Object> body = new LinkedHashMap<String, Object>();
		body.put("error", e);
		return new ResponseEntity<Object>(body, status);
	}
	
	/** What the current user may do: PHCs and roles. */
	@RequestMapping(value = "/scope", method = RequestMethod.GET)
	public ResponseEntity<Object> scope() {
		return answer(() -> {
			List<Map<String, String>> phcs = new ArrayList<Map<String, String>>();
			for (Location l : StaffAccounts.scope()) {
				Map<String, String> m = new LinkedHashMap<String, String>();
				m.put("uuid", l.getUuid());
				m.put("name", l.getName());
				phcs.add(m);
			}
			Map<String, Object> out = new LinkedHashMap<String, Object>();
			out.put("canManageAll", StaffAccounts.managesAll());
			out.put("phcs", phcs);
			out.put("roles", StaffAccounts.assignableRoles());
			return out;
		});
	}
	
	@RequestMapping(method = RequestMethod.GET)
	public ResponseEntity<Object> list(@RequestParam("location") String location) {
		return answer(() -> StaffAccounts.list(location));
	}
	
	@RequestMapping(method = RequestMethod.POST)
	public ResponseEntity<Object> create(@RequestBody Map<String, String> body) {
		return answer(() -> {
			StaffAccounts.Created c = StaffAccounts.create(body.get("givenName"), body.get("familyName"), body.get("gender"),
			    body.get("phone"), body.get("role"), body.get("location"));
			Map<String, Object> out = new LinkedHashMap<String, Object>();
			out.put("uuid", c.user.getUuid());
			out.put("username", c.user.getUsername());
			out.put("temporaryPassword", c.temporaryPassword);
			return out;
		});
	}
	
	@RequestMapping(value = "/{uuid}/reset-password", method = RequestMethod.POST)
	public ResponseEntity<Object> resetPassword(@PathVariable("uuid") String uuid) {
		return answer(() -> {
			Map<String, Object> out = new LinkedHashMap<String, Object>();
			out.put("temporaryPassword", StaffAccounts.resetPassword(uuid));
			return out;
		});
	}
	
	@RequestMapping(value = "/{uuid}/disable", method = RequestMethod.POST)
	public ResponseEntity<Object> disable(@PathVariable("uuid") String uuid,
	        @RequestBody(required = false) Map<String, String> body) {
		return answer(() -> {
			User u = StaffAccounts.disable(uuid, body != null ? body.get("reason") : null);
			Map<String, Object> out = new LinkedHashMap<String, Object>();
			out.put("disabled", Boolean.TRUE.equals(u.getRetired()));
			return out;
		});
	}
	
	@RequestMapping(value = "/{uuid}/enable", method = RequestMethod.POST)
	public ResponseEntity<Object> enable(@PathVariable("uuid") String uuid) {
		return answer(() -> {
			User u = StaffAccounts.enable(uuid);
			Map<String, Object> out = new LinkedHashMap<String, Object>();
			out.put("disabled", Boolean.TRUE.equals(u.getRetired()));
			return out;
		});
	}
}
