/**
 * This Source Code Form is subject to the terms of the Mozilla Public License,
 * v. 2.0. If a copy of the MPL was not distributed with this file, You can
 * obtain one at http://mozilla.org/MPL/2.0/. OpenMRS is also distributed under
 * the terms of the Healthcare Disclaimer located at http://openmrs.org/license.
 *
 * Copyright (C) OpenMRS Inc. OpenMRS is a registered trademark and the OpenMRS
 * graphic logo is a trademark of OpenMRS Inc.
 */
package org.openmrs.module.medihealth.web.filter;

import java.io.IOException;
import java.util.regex.Pattern;

import javax.servlet.Filter;
import javax.servlet.FilterChain;
import javax.servlet.FilterConfig;
import javax.servlet.ServletException;
import javax.servlet.ServletRequest;
import javax.servlet.ServletResponse;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import javax.servlet.http.HttpServletResponseWrapper;

import org.openmrs.User;
import org.openmrs.api.context.Context;
import org.openmrs.module.medihealth.staff.StaffAccounts;

/**
 * MediHealth (2026-12-01): a user whose {@code forcePassword} user property is "true" (new staff
 * account, or a password reset) must change the password before doing anything else.
 * <ul>
 * <li>Allowed: the session (log in/out), changing the own password, system settings, and the login
 * / change-password / logout pages with their scripts.</li>
 * <li>Any other REST/FHIR call: 403 "Please change your password before continuing".</li>
 * <li>Any other app page: redirected to the change-password page.</li>
 * <li>After a successful POST to /ws/rest/v1/password the flag is cleared.</li>
 * </ul>
 */
public class ForcePasswordChangeFilter implements Filter {
	
	private static final Pattern ALLOWED_API = Pattern
	        .compile("^/ws/rest/v1/(session|password|systemsetting|locale|module|frontend)(/.*)?$");
	
	private static final Pattern ALLOWED_PAGE = Pattern.compile("^/spa/(login|logout|change-password)(/.*)?$");
	
	@Override
	public void init(FilterConfig filterConfig) {
	}
	
	@Override
	public void destroy() {
	}
	
	@Override
	public void doFilter(ServletRequest req, ServletResponse res, FilterChain chain) throws IOException, ServletException {
		HttpServletRequest request = (HttpServletRequest) req;
		HttpServletResponse response = (HttpServletResponse) res;
		if (!mustChangePassword()) {
			chain.doFilter(req, res);
			return;
		}
		String path = request.getRequestURI().substring(request.getContextPath().length());
		boolean api = path.startsWith("/ws/");
		if (api && !ALLOWED_API.matcher(path).matches()) {
			response.setStatus(HttpServletResponse.SC_FORBIDDEN);
			response.setContentType("application/json;charset=UTF-8");
			response.getWriter().write(
			    "{\"error\":{\"code\":\"medihealth.mustChangePassword\","
			            + "\"message\":\"Please change your password before continuing\"}}");
			return;
		}
		if (!api && isAppPage(request, path) && !ALLOWED_PAGE.matcher(path).matches()) {
			response.sendRedirect(request.getContextPath() + "/spa/change-password");
			return;
		}
		if (path.equals("/ws/rest/v1/password") && "POST".equalsIgnoreCase(request.getMethod())) {
			StatusCapture capture = new StatusCapture(response);
			chain.doFilter(req, capture);
			if (capture.status < 300) {
				clearFlag();
			}
			return;
		}
		chain.doFilter(req, res);
	}
	
	/** Remembers the status the password change answered with (works with servlet API 2.5). */
	static class StatusCapture extends HttpServletResponseWrapper {
		
		int status = HttpServletResponse.SC_OK;
		
		StatusCapture(HttpServletResponse response) {
			super(response);
		}
		
		@Override
		public void setStatus(int sc) {
			status = sc;
			super.setStatus(sc);
		}
		
		@Override
		public void sendError(int sc) throws IOException {
			status = sc;
			super.sendError(sc);
		}
		
		@Override
		public void sendError(int sc, String msg) throws IOException {
			status = sc;
			super.sendError(sc, msg);
		}
	}
	
	static boolean mustChangePassword() {
		if (!Context.isSessionOpen() || !Context.isAuthenticated()) {
			return false;
		}
		User u = Context.getAuthenticatedUser();
		return u != null && "true".equals(u.getUserProperty(StaffAccounts.FORCE_PASSWORD));
	}
	
	/** An HTML page of the O3 app (not its scripts, styles or images). */
	static boolean isAppPage(HttpServletRequest request, String path) {
		if (!"GET".equalsIgnoreCase(request.getMethod()) || !path.startsWith("/spa")) {
			return false;
		}
		String last = path.substring(path.lastIndexOf('/') + 1);
		return !last.contains(".");
	}
	
	static void clearFlag() {
		Integer id = Context.getAuthenticatedUser().getUserId();
		Context.addProxyPrivilege("Edit Users");
		Context.addProxyPrivilege("Get Users");
		try {
			// the password change has just loaded this user into the Hibernate session: use that copy,
			// not the one kept in the HTTP session (saving both gives NonUniqueObjectException)
			User u = Context.getUserService().getUser(id);
			Context.getUserService().removeUserProperty(u, StaffAccounts.FORCE_PASSWORD);
			Context.refreshAuthenticatedUser();
		}
		finally {
			Context.removeProxyPrivilege("Edit Users");
			Context.removeProxyPrivilege("Get Users");
		}
	}
}
