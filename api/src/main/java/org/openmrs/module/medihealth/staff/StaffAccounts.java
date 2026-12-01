/**
 * This Source Code Form is subject to the terms of the Mozilla Public License,
 * v. 2.0. If a copy of the MPL was not distributed with this file, You can
 * obtain one at http://mozilla.org/MPL/2.0/. OpenMRS is also distributed under
 * the terms of the Healthcare Disclaimer located at http://openmrs.org/license.
 *
 * Copyright (C) OpenMRS Inc. OpenMRS is a registered trademark and the OpenMRS
 * graphic logo is a trademark of OpenMRS Inc.
 */
package org.openmrs.module.medihealth.staff;

import java.lang.reflect.Method;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.apache.commons.lang3.StringUtils;
import org.openmrs.Location;
import org.openmrs.LocationTag;
import org.openmrs.OpenmrsObject;
import org.openmrs.Person;
import org.openmrs.PersonAttribute;
import org.openmrs.PersonAttributeType;
import org.openmrs.PersonName;
import org.openmrs.Privilege;
import org.openmrs.Provider;
import org.openmrs.Role;
import org.openmrs.User;
import org.openmrs.api.APIAuthenticationException;
import org.openmrs.api.UserService;
import org.openmrs.api.context.Context;

/**
 * MediHealth (2026-12-01): individual staff accounts for PHC staff, managed by the PHC's
 * Officer-in-Charge (own PHC) or by central admins (every PHC).
 * <ul>
 * <li>A new account gets exactly one "Staff: *" role, one PHC (default location + datafilter
 * grant), a provider record, a temporary password and {@code forcePassword=true}, so the user must
 * choose a new password at first login (see the web layer's ForcePasswordChangeFilter).</li>
 * <li>"Manage Staff Accounts": own PHC(s) only (the PHCs the manager is granted in datafilter), and
 * only the five job roles; Officer-in-Charge accounts and the old shared logins are central only.</li>
 * <li>"Manage All Staff Accounts" (or a superuser): every PHC ("Facility Location"), all six roles,
 * and disabling the shared logins.</li>
 * </ul>
 * The few OpenMRS privileges needed to create users are added as proxy privileges only for the
 * duration of each operation, after the checks above.
 */
public class StaffAccounts {
	
	public static final String MANAGE_OWN = "Manage Staff Accounts";
	
	public static final String MANAGE_ALL = "Manage All Staff Accounts";
	
	public static final String FORCE_PASSWORD = "forcePassword";
	
	public static final String OIC_ROLE = "Staff: Officer-in-Charge";
	
	public static final List<String> JOB_ROLES = Collections.unmodifiableList(Arrays.asList("Staff: Records Officer",
	    "Staff: Nurse / Midwife", "Staff: Clinician / Medical Officer", "Staff: Laboratory Technician",
	    "Staff: Pharmacist / Pharmacy Technician"));
	
	static final String FACILITY_TAG = "Facility Location";
	
	static final String PHONE_ATTRIBUTE = "Telephone Number";
	
	static final String DATAFILTER_SERVICE = "org.openmrs.module.datafilter.impl.api.DataFilterService";
	
	private static final String[] PROXY = { "Add Users", "Edit Users", "Get Users", "Edit User Passwords", "Add People",
	        "Edit People", "Get People", "Manage Providers", "Get Providers", "Get Roles", "Get Privileges",
	        "Get Locations", "Get Person Attribute Types", "View Users", "View People", "View Locations" };
	
	private static final SecureRandom RANDOM = new SecureRandom();
	
	// ------------------------------------------------------------------ who may do what
	
	public static boolean managesAll() {
		User u = Context.getAuthenticatedUser();
		return u != null && (u.isSuperUser() || Context.hasPrivilege(MANAGE_ALL));
	}
	
	/** The PHCs the current user may manage staff for; empty = none. */
	public static List<Location> scope() {
		if (!Context.isAuthenticated()) {
			return Collections.emptyList();
		}
		List<Location> facilities = withProxy(() -> {
			LocationTag tag = Context.getLocationService().getLocationTagByName(FACILITY_TAG);
			return tag == null ? new ArrayList<Location>() : Context.getLocationService().getLocationsByTag(tag);
		});
		if (managesAll()) {
			return facilities;
		}
		if (!Context.hasPrivilege(MANAGE_OWN)) {
			return Collections.emptyList();
		}
		Set<String> mine = grantedLocationIds(Context.getAuthenticatedUser());
		List<Location> out = new ArrayList<Location>();
		for (Location l : facilities) {
			if (mine.contains(String.valueOf(l.getLocationId()))) {
				out.add(l);
			}
		}
		return out;
	}
	
	public static List<String> assignableRoles() {
		List<String> roles = new ArrayList<String>(JOB_ROLES);
		if (managesAll()) {
			roles.add(OIC_ROLE);
		}
		return roles;
	}
	
	// ------------------------------------------------------------------ listing
	
	/** Staff (Staff: roles) and old shared logins granted to this PHC. */
	public static Map<String, List<Map<String, Object>>> list(String locationUuid) {
		Location phc = phcInScope(locationUuid);
		return withProxy(() -> {
			List<Map<String, Object>> staff = new ArrayList<Map<String, Object>>();
			List<Map<String, Object>> shared = new ArrayList<Map<String, Object>>();
			for (User u : usersGrantedTo(phc)) {
				if (u.isSuperUser()) {
					continue;
				}
				(staffRole(u) != null ? staff : shared).add(describe(u));
			}
			Map<String, List<Map<String, Object>>> out = new LinkedHashMap<String, List<Map<String, Object>>>();
			out.put("staff", staff);
			out.put("shared", shared);
			return out;
		});
	}
	
	// ------------------------------------------------------------------ changes
	
	public static class Created {
		
		public final User user;
		
		public final String temporaryPassword;
		
		Created(User user, String temporaryPassword) {
			this.user = user;
			this.temporaryPassword = temporaryPassword;
		}
	}
	
	public static Created create(String givenName, String familyName, String gender, String phone, String roleName,
	        String locationUuid) {
		final Location phc = phcInScope(locationUuid);
		if (!assignableRoles().contains(roleName)) {
			throw new APIAuthenticationException("You may not give the role " + roleName);
		}
		final String given = clean(givenName), family = clean(familyName);
		if (given == null || family == null) {
			throw new IllegalArgumentException("First name and family name are required");
		}
		final String sex = "F".equalsIgnoreCase(gender) || "M".equalsIgnoreCase(gender) ? gender.toUpperCase() : null;
		if (sex == null) {
			throw new IllegalArgumentException("Sex must be F or M");
		}
		final String digits = phone == null ? "" : phone.replaceAll("[^0-9+]", "");
		return withProxy(() -> {
			UserService us = Context.getUserService();
			Role role = us.getRole(roleName);
			if (role == null) {
				throw new IllegalArgumentException("The role " + roleName + " does not exist on this server");
			}
			List<String> extra = rolePrivileges(role); // core only lets you give a role whose privileges you hold
			addProxy(extra);
			try {
				Person person = new Person();
				person.addName(new PersonName(given, null, family));
				person.setGender(sex);
				PersonAttributeType phoneType = Context.getPersonService().getPersonAttributeTypeByName(PHONE_ATTRIBUTE);
				if (phoneType != null && !digits.isEmpty()) {
					person.addAttribute(new PersonAttribute(phoneType, digits));
				}
				User user = new User(person);
				user.setUsername(freeUsername(given, family));
				user.addRole(role);
				user.setUserProperty("defaultLocation", phc.getUuid());
				user.setUserProperty(FORCE_PASSWORD, "true");
				String password = temporaryPassword();
				user = us.createUser(user, password);
				Provider provider = new Provider();
				provider.setPerson(user.getPerson());
				provider.setIdentifier(user.getUsername().toUpperCase());
				Context.getProviderService().saveProvider(provider);
				grant(user, phc);
				return new Created(user, password);
			}
			finally {
				removeProxy(extra);
			}
		});
	}
	
	/** New temporary password; the user must change it at next login. Unlocks a locked account. */
	public static String resetPassword(String userUuid) {
		final User user = manageable(userUuid, false);
		return withProxyFor(user, () -> {
			String password = temporaryPassword();
			UserService us = Context.getUserService();
			us.changePassword(user, password);
			us.setUserProperty(user, FORCE_PASSWORD, "true");
			us.removeUserProperty(user, "loginAttempts");
			us.removeUserProperty(user, "lockoutTimestamp");
			return password;
		});
	}
	
	public static User disable(String userUuid, String reason) {
		final User user = manageable(userUuid, true);
		if (user.equals(Context.getAuthenticatedUser())) {
			throw new IllegalArgumentException("You cannot disable your own account");
		}
		return withProxyFor(user, () -> Context.getUserService().retireUser(user,
		    StringUtils.defaultIfBlank(reason, "Disabled by " + Context.getAuthenticatedUser().getUsername())));
	}
	
	public static User enable(String userUuid) {
		final User user = manageable(userUuid, true);
		return withProxyFor(user, () -> Context.getUserService().unretireUser(user));
	}
	
	// ------------------------------------------------------------------ helpers
	
	/**
	 * The user, if the current user may manage it (in scope; shared logins and OICs only for
	 * central).
	 */
	static User manageable(String userUuid, boolean allowShared) {
		List<Location> scope = scope();
		if (scope.isEmpty()) {
			throw new APIAuthenticationException("Privileges required: " + MANAGE_OWN);
		}
		User user = withProxy(() -> Context.getUserService().getUserByUuid(userUuid));
		if (user == null) {
			throw new IllegalArgumentException("No such user");
		}
		if (user.isSuperUser()) {
			throw new APIAuthenticationException("Administrator accounts are not managed here");
		}
		Set<String> granted = withProxy(() -> grantedLocationIds(user));
		boolean inScope = false;
		for (Location l : scope) {
			inScope |= granted.contains(String.valueOf(l.getLocationId()));
		}
		if (!inScope) {
			throw new APIAuthenticationException("This account is not at a PHC you manage");
		}
		String role = staffRole(user);
		if (!managesAll() && (role == null || !JOB_ROLES.contains(role))) {
			throw new APIAuthenticationException("Only central admins manage this account");
		}
		if (role == null && !allowShared) {
			throw new APIAuthenticationException("This is a shared login; disable it instead");
		}
		return user;
	}
	
	static Location phcInScope(String locationUuid) {
		for (Location l : scope()) {
			if (l.getUuid().equals(locationUuid)) {
				return l;
			}
		}
		throw new APIAuthenticationException("You do not manage staff at this PHC");
	}
	
	static String staffRole(User u) {
		for (Role r : u.getRoles()) {
			if (r.getRole().startsWith("Staff: ")) {
				return r.getRole();
			}
		}
		return null;
	}
	
	static Map<String, Object> describe(User u) {
		Map<String, Object> m = new LinkedHashMap<String, Object>();
		m.put("uuid", u.getUuid());
		m.put("username", u.getUsername());
		m.put("name", u.getPersonName() != null ? u.getPersonName().getFullName() : null);
		String role = staffRole(u);
		List<String> roles = new ArrayList<String>();
		for (Role r : u.getRoles()) {
			roles.add(r.getRole());
		}
		m.put("role", role);
		m.put("roles", roles);
		m.put("disabled", Boolean.TRUE.equals(u.getRetired()));
		m.put("mustChangePassword", "true".equals(u.getUserProperty(FORCE_PASSWORD)));
		String last = u.getUserProperty("lastLoginTimestamp");
		m.put("lastLogin", StringUtils.isNumeric(last) ? Long.valueOf(last) : null);
		PersonAttribute phone = u.getPerson() != null ? u.getPerson().getAttribute(PHONE_ATTRIBUTE) : null;
		m.put("phone", phone != null ? phone.getValue() : null);
		return m;
	}
	
	static String freeUsername(String given, String family) {
		String base = (given + "." + family).toLowerCase().replaceAll("[^a-z0-9.]", "");
		base = StringUtils.strip(base, ".");
		if (base.length() < 3) {
			base = "staff" + base;
		}
		// hasDuplicateUsername also sees disabled (retired) accounts, getUserByUsername does not
		User probe = new User();
		probe.setUsername(base);
		for (int i = 2; Context.getUserService().hasDuplicateUsername(probe); i++) {
			probe.setUsername(base + i);
		}
		return probe.getUsername();
	}
	
	/** 10 characters: upper, lower and digits (meets the security.password* rules), no look-alikes. */
	static String temporaryPassword() {
		String upper = "ABCDEFGHJKLMNPQRSTUVWXYZ", lower = "abcdefghijkmnpqrstuvwxyz", digits = "23456789";
		List<Character> c = new ArrayList<Character>();
		for (int i = 0; i < 2; i++) {
			c.add(upper.charAt(RANDOM.nextInt(upper.length())));
		}
		for (int i = 0; i < 5; i++) {
			c.add(lower.charAt(RANDOM.nextInt(lower.length())));
		}
		for (int i = 0; i < 3; i++) {
			c.add(digits.charAt(RANDOM.nextInt(digits.length())));
		}
		Collections.shuffle(c, RANDOM);
		StringBuilder sb = new StringBuilder();
		for (Character ch : c) {
			sb.append(ch);
		}
		return sb.toString();
	}
	
	static String clean(String s) {
		String t = StringUtils.trimToNull(s);
		return t == null ? null : t.replaceAll("\\s+", " ");
	}
	
	static List<String> rolePrivileges(Role role) {
		Set<String> out = new LinkedHashSet<String>();
		Set<Role> all = new LinkedHashSet<Role>();
		all.add(role);
		all.addAll(role.getAllParentRoles());
		for (Role r : all) {
			if (r.getPrivileges() != null) {
				for (Privilege p : r.getPrivileges()) {
					out.add(p.getPrivilege());
				}
			}
		}
		out.removeAll(Arrays.asList(PROXY));
		return new ArrayList<String>(out);
	}
	
	// --- datafilter (called through the class loader so the module has no build dependency on it)
	
	static Object dataFilter() {
		try {
			Class<?> c = Context.loadClass(DATAFILTER_SERVICE);
			return Context.getService(c);
		}
		catch (Exception e) {
			throw new IllegalStateException("The datafilter module is not available", e);
		}
	}
	
	static void grant(User user, Location phc) {
		try {
			Object svc = dataFilter();
			Method m = svc.getClass().getMethod("grantAccess", OpenmrsObject.class, OpenmrsObject.class);
			m.invoke(svc, user, phc);
		}
		catch (ReflectiveOperationException e) {
			throw new IllegalStateException("Could not give the user access to " + phc.getName(), e);
		}
	}
	
	static Set<String> grantedLocationIds(User user) {
		Set<String> out = new LinkedHashSet<String>();
		try {
			Object svc = dataFilter();
			Method m = svc.getClass().getMethod("getEntityBasisMaps", OpenmrsObject.class, String.class);
			for (Object map : (Collection<?>) m.invoke(svc, user, Location.class.getName())) {
				out.add(String.valueOf(map.getClass().getMethod("getBasisIdentifier").invoke(map)));
			}
		}
		catch (ReflectiveOperationException e) {
			throw new IllegalStateException("Could not read the user's PHC", e);
		}
		return out;
	}
	
	static List<User> usersGrantedTo(Location phc) {
		List<User> out = new ArrayList<User>();
		try {
			Object svc = dataFilter();
			Method m = svc.getClass().getMethod("getEntityBasisMapsByBasis", String.class, OpenmrsObject.class);
			for (Object map : (Collection<?>) m.invoke(svc, User.class.getName(), phc)) {
				String id = String.valueOf(map.getClass().getMethod("getEntityIdentifier").invoke(map));
				if (StringUtils.isNumeric(id)) {
					User u = Context.getUserService().getUser(Integer.valueOf(id));
					if (u != null) {
						out.add(u);
					}
				}
			}
		}
		catch (ReflectiveOperationException e) {
			throw new IllegalStateException("Could not list the users of " + phc.getName(), e);
		}
		return out;
	}
	
	// --- proxy privileges for one operation
	
	interface Work<T> {
		
		T run();
	}
	
	static <T> T withProxy(Work<T> work) {
		List<String> p = Arrays.asList(PROXY);
		addProxy(p);
		try {
			return work.run();
		}
		finally {
			removeProxy(p);
		}
	}
	
	/**
	 * Saving a user makes core check that the current user holds every privilege of the user's
	 * roles ("You must have the following privileges in order to assign them"); an OIC resetting a
	 * Records Officer's password does not hold the registration privileges. The checks in
	 * {@link #manageable(String, boolean)} have already passed, so lend them for this operation.
	 */
	static <T> T withProxyFor(User user, Work<T> work) {
		List<String> extra = new ArrayList<String>();
		for (Role r : user.getRoles()) {
			extra.addAll(rolePrivileges(r));
		}
		addProxy(extra);
		try {
			return withProxy(work);
		}
		finally {
			removeProxy(extra);
		}
	}
	
	static void addProxy(List<String> privileges) {
		for (String p : privileges) {
			Context.addProxyPrivilege(p);
		}
	}
	
	static void removeProxy(List<String> privileges) {
		for (String p : privileges) {
			Context.removeProxyPrivilege(p);
		}
	}
}
