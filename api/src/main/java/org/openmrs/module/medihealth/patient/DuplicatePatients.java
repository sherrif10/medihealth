package org.openmrs.module.medihealth.patient;

import org.apache.commons.lang3.StringUtils;
import org.hibernate.FlushMode;
import org.hibernate.Session;
import org.hibernate.SessionFactory;
import org.openmrs.Patient;
import org.openmrs.PatientIdentifier;
import org.openmrs.PersonAttribute;
import org.openmrs.PersonName;
import org.openmrs.api.context.Context;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collection;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * MediHealth (2026-12-08): duplicate patient detection at registration.
 * <p>
 * Candidates are found with HQL on Patient as the logged-in user, so the data filter keeps them to
 * the PHC(s) the user may see: a PHC never learns about another PHC's patients. Each candidate is
 * scored on name (also swapped first/last name and one-letter spelling differences), sex, date of
 * birth or age, phone number (own or next of kin) and unique identifiers:
 * <ul>
 * <li><b>CONFIRMED</b>: the same unique identifier (e.g. NIN): this is the same person.</li>
 * <li><b>STRONG</b> (registration is held until someone reviews it): name + sex + date of birth, or
 * name + phone, or a similar name + sex + date of birth + phone.</li>
 * <li><b>POSSIBLE</b> (shown, never blocks): the same name and sex only, a similar name with a
 * close age, or the same phone and age with another name. Matching names alone never block.</li>
 * </ul>
 */
public class DuplicatePatients {
	
	public static final String ENABLED = "medihealth.duplicateCheck.enabled";
	
	/**
	 * Person attribute recording that a user reviewed the possible duplicates and registered
	 * anyway.
	 */
	public static final String REVIEW_ATTRIBUTE = "d4f1c2b3-8e6a-4b7d-9c05-1a2b3c4d5e61";
	
	public static final String PHONE_ATTRIBUTE = "14d4f066-15f5-102d-96e4-000c29c2a5d7";
	
	/** "Next of Kin Phone": many children are reachable only through it. */
	public static final String NEXT_OF_KIN_PHONE_NAME = "Next of Kin Phone";
	
	public enum Level {
		NONE,
		POSSIBLE,
		STRONG,
		CONFIRMED
	}
	
	/** What the registration form knows about the new patient. */
	public static class Query {
		
		public String givenName;
		
		public String middleName;
		
		public String familyName;
		
		public String gender;
		
		public Date birthdate;
		
		public boolean birthdateEstimated;
		
		public List<String> phones = new ArrayList<String>();
		
		public List<String> identifiers = new ArrayList<String>();
		
		/** When editing: the patient itself is not its own duplicate. */
		public String excludePatientUuid;
	}
	
	public static class Match {
		
		public Patient patient;
		
		public Level level = Level.NONE;
		
		public List<String> reasons = new ArrayList<String>();
	}
	
	public static boolean enabled() {
		return !"false".equalsIgnoreCase(StringUtils.trim(Context.getAdministrationService().getGlobalProperty(ENABLED,
		    "true")));
	}
	
	/** Matches above NONE, strongest first. */
	public static List<Match> find(Query q) {
		Session session = null;
		FlushMode before = null;
		try {
			session = Context.getRegisteredComponent("sessionFactory", SessionFactory.class).getCurrentSession();
			before = session.getHibernateFlushMode();
			session.setHibernateFlushMode(FlushMode.MANUAL); // never flush a half-built new patient
		}
		catch (RuntimeException e) {
			session = null;
		}
		try {
			List<Match> out = new ArrayList<Match>();
			for (Patient p : candidates(q)) {
				if (q.excludePatientUuid != null && q.excludePatientUuid.equals(p.getUuid())) {
					continue;
				}
				Match m = score(q, p);
				if (m.level != Level.NONE) {
					out.add(m);
				}
			}
			out.sort((a, b) -> b.level.compareTo(a.level));
			return out;
		}
		finally {
			if (session != null && before != null) {
				session.setHibernateFlushMode(before);
			}
		}
	}
	
	public static Level strongest(List<Match> matches) {
		return matches.isEmpty() ? Level.NONE : matches.get(0).level;
	}
	
	// ---- candidates (HQL on Patient: filtered to the user's PHC by the data filter) ----
	
	static Collection<Patient> candidates(Query q) {
		Set<Patient> found = new LinkedHashSet<Patient>();
		Session s = Context.getRegisteredComponent("sessionFactory", SessionFactory.class).getCurrentSession();
		Set<String> names = new LinkedHashSet<String>();
		for (String n : new String[] { q.givenName, q.familyName }) {
			String v = StringUtils.lowerCase(StringUtils.trimToNull(n), Locale.ROOT);
			if (v != null && v.length() >= 2) {
				names.add(v);
			}
		}
		if (!names.isEmpty()) {
			found.addAll(s
			        .createQuery(
			            "select distinct p from Patient p join p.names n where p.voided = false"
			                    + " and n.voided = false and (lower(n.givenName) in (:names) or lower(n.familyName) in (:names))",
			            Patient.class).setParameterList("names", names).setMaxResults(300).list());
		}
		for (String phone : q.phones) {
			String tail = phoneKey(phone);
			if (tail == null) {
				continue;
			}
			List<Integer> ids = s
			        .createQuery(
			            "select a.person.personId from PersonAttribute a where a.voided = false"
			                    + " and (a.attributeType.uuid = :phone or a.attributeType.name = :nok) and a.value like :tail",
			            Integer.class).setParameter("phone", PHONE_ATTRIBUTE).setParameter("nok", NEXT_OF_KIN_PHONE_NAME)
			        .setParameter("tail", "%" + tail.substring(tail.length() - 7)).setMaxResults(200).list();
			if (!ids.isEmpty()) {
				found.addAll(s.createQuery("from Patient p where p.voided = false and p.patientId in (:ids)", Patient.class)
				        .setParameterList("ids", ids).list());
			}
		}
		for (String id : q.identifiers) {
			if (StringUtils.isBlank(id)) {
				continue;
			}
			found.addAll(s
			        .createQuery(
			            "select distinct p from Patient p join p.identifiers i where p.voided = false"
			                    + " and i.voided = false and i.identifier = :id", Patient.class)
			        .setParameter("id", id.trim()).list());
		}
		return found;
	}
	
	// ---- scoring ----
	
	static Match score(Query q, Patient p) {
		Match m = new Match();
		m.patient = p;
		boolean idMatch = false;
		for (PatientIdentifier pi : p.getActiveIdentifiers()) {
			for (String id : q.identifiers) {
				if (StringUtils.isNotBlank(id) && id.trim().equalsIgnoreCase(pi.getIdentifier())) {
					idMatch = true;
					m.reasons.add("same "
					        + (pi.getIdentifierType() != null ? pi.getIdentifierType().getName() : "identifier"));
				}
			}
		}
		NameMatch name = NameMatch.NONE;
		for (PersonName n : p.getNames()) {
			if (!Boolean.TRUE.equals(n.getVoided())) {
				NameMatch nm = nameMatch(q.givenName, q.familyName, n.getGivenName(), n.getFamilyName());
				if (nm.ordinal() > name.ordinal()) {
					name = nm;
				}
			}
		}
		boolean sameSex = q.gender != null && p.getGender() != null
		        && q.gender.substring(0, 1).equalsIgnoreCase(p.getGender().substring(0, 1));
		Dob dob = dobMatch(q.birthdate, q.birthdateEstimated, p.getBirthdate(),
		    Boolean.TRUE.equals(p.getBirthdateEstimated()));
		boolean phone = false;
		Set<String> theirs = new LinkedHashSet<String>();
		for (PersonAttribute a : p.getActiveAttributes()) {
			if (a.getAttributeType() != null
			        && (PHONE_ATTRIBUTE.equals(a.getAttributeType().getUuid()) || NEXT_OF_KIN_PHONE_NAME.equalsIgnoreCase(a
			                .getAttributeType().getName()))) {
				String k = phoneKey(a.getValue());
				if (k != null) {
					theirs.add(k);
				}
			}
		}
		for (String ph : q.phones) {
			String k = phoneKey(ph);
			if (k != null && theirs.contains(k)) {
				phone = true;
			}
		}
		if (name == NameMatch.EXACT) {
			m.reasons.add("same name");
		} else if (name == NameMatch.SWAPPED) {
			m.reasons.add("same name (first and last name swapped)");
		} else if (name == NameMatch.SIMILAR) {
			m.reasons.add("similar name");
		}
		if (sameSex) {
			m.reasons.add("same sex");
		}
		if (dob == Dob.EXACT) {
			m.reasons.add("same date of birth");
		} else if (dob == Dob.CLOSE) {
			m.reasons.add("about the same age");
		}
		if (phone) {
			m.reasons.add("same phone number");
		}
		boolean sameName = name == NameMatch.EXACT || name == NameMatch.SWAPPED;
		boolean anyName = sameName || name == NameMatch.SIMILAR;
		if (idMatch) {
			m.level = Level.CONFIRMED;
		} else if ((anyName && sameSex && dob == Dob.EXACT && (sameName || phone)) || (sameName && phone)
		        || (sameName && sameSex && dob == Dob.CLOSE && phone)) {
			m.level = Level.STRONG;
		} else if ((sameName && sameSex) || (anyName && sameSex && dob != Dob.NONE) || (phone && dob != Dob.NONE && sameSex)) {
			m.level = Level.POSSIBLE;
		}
		return m;
	}
	
	enum NameMatch {
		NONE,
		SIMILAR,
		SWAPPED,
		EXACT
	}
	
	enum Dob {
		NONE,
		CLOSE,
		EXACT
	}
	
	static String norm(String s) {
		return s == null ? "" : s.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}]", "");
	}
	
	static NameMatch nameMatch(String given, String family, String theirGiven, String theirFamily) {
		String g = norm(given), f = norm(family), tg = norm(theirGiven), tf = norm(theirFamily);
		if (g.isEmpty() || f.isEmpty() || tg.isEmpty() || tf.isEmpty()) {
			return NameMatch.NONE;
		}
		if (g.equals(tg) && f.equals(tf)) {
			return NameMatch.EXACT;
		}
		if (g.equals(tf) && f.equals(tg)) {
			return NameMatch.SWAPPED;
		}
		if ((close(g, tg) && close(f, tf)) || (close(g, tf) && close(f, tg))) {
			return NameMatch.SIMILAR;
		}
		return NameMatch.NONE;
	}
	
	/**
	 * Equal, or one letter different/missing/extra for names of 4+ letters (Elizabeth / Elisabeth).
	 */
	static boolean close(String a, String b) {
		if (a.equals(b)) {
			return true;
		}
		if (Math.min(a.length(), b.length()) < 4 || Math.abs(a.length() - b.length()) > 1) {
			return false;
		}
		int i = 0, j = 0, edits = 0;
		while (i < a.length() && j < b.length()) {
			if (a.charAt(i) == b.charAt(j)) {
				i++;
				j++;
				continue;
			}
			if (++edits > 1) {
				return false;
			}
			if (a.length() > b.length()) {
				i++;
			} else if (b.length() > a.length()) {
				j++;
			} else {
				i++;
				j++;
			}
		}
		return edits + (a.length() - i) + (b.length() - j) <= 1;
	}
	
	static Dob dobMatch(Date a, boolean aEstimated, Date b, boolean bEstimated) {
		if (a == null || b == null) {
			return Dob.NONE;
		}
		Calendar ca = Calendar.getInstance(), cb = Calendar.getInstance();
		ca.setTime(a);
		cb.setTime(b);
		boolean sameDay = ca.get(Calendar.YEAR) == cb.get(Calendar.YEAR)
		        && ca.get(Calendar.DAY_OF_YEAR) == cb.get(Calendar.DAY_OF_YEAR);
		if (sameDay && !aEstimated && !bEstimated) {
			return Dob.EXACT;
		}
		long days = Math.abs(a.getTime() - b.getTime()) / (24L * 3600 * 1000);
		boolean estimated = aEstimated || bEstimated;
		return sameDay || (estimated ? days <= 400 : days <= 0) ? Dob.CLOSE : Dob.NONE;
	}
	
	/**
	 * The last 10 digits of a Nigerian number (0803..., +234803..., 234803...), or null if too
	 * short.
	 */
	static String phoneKey(String phone) {
		if (phone == null) {
			return null;
		}
		String d = phone.replaceAll("\\D", "");
		if (d.length() < 7) {
			return null;
		}
		return d.length() > 10 ? d.substring(d.length() - 10) : d;
	}
	
	// ---- review log ----
	
	/** What stays on the patient's "Duplicate review" attribute (50 characters at most). */
	public static String shortReviewValue() {
		return "Not a duplicate: reviewed " + new java.text.SimpleDateFormat("yyyy-MM-dd").format(new Date());
	}
	
	/**
	 * Keeps the full review note (who, which patients, why) in medihealth_duplicate_review. Save
	 * handlers run before the service's transaction starts, so this writes in a short transaction
	 * of its own.
	 */
	public static void logReview(Patient patient, String note) {
		org.springframework.transaction.PlatformTransactionManager tm = Context.getRegisteredComponent("transactionManager",
		    org.springframework.transaction.PlatformTransactionManager.class);
		new org.springframework.transaction.support.TransactionTemplate(tm).execute(status -> {
			insertReview(patient, note);
			return null;
		});
	}
	
	private static void insertReview(Patient patient, String note) {
		Session s = Context.getRegisteredComponent("sessionFactory", SessionFactory.class).getCurrentSession();
		s.createNativeQuery(
		    "insert into medihealth_duplicate_review (patient_uuid, note, reviewed_by, date_reviewed, uuid)"
		            + " values (:patient, :note, :user, :now, :uuid)")
		        .setParameter("patient", patient.getUuid())
		        .setParameter("note", StringUtils.abbreviate(StringUtils.trimToEmpty(note), 2000))
		        .setParameter("user",
		            Context.getAuthenticatedUser() != null ? Context.getAuthenticatedUser().getUserId() : null)
		        .setParameter("now", new Date()).setParameter("uuid", java.util.UUID.randomUUID().toString())
		        .executeUpdate();
	}
	
	/** The review notes of one patient, or the latest ones (patientUuid null), newest first. */
	@SuppressWarnings("unchecked")
	public static List<Map<String, Object>> reviews(String patientUuid, int limit) {
		Session s = Context.getRegisteredComponent("sessionFactory", SessionFactory.class).getCurrentSession();
		org.hibernate.query.NativeQuery<?> q = s
		        .createNativeQuery("select r.patient_uuid, r.note, u.username, r.date_reviewed"
		                + " from medihealth_duplicate_review r left join users u on u.user_id = r.reviewed_by"
		                + (patientUuid != null ? " where r.patient_uuid = :patient" : "") + " order by r.date_reviewed desc");
		if (patientUuid != null) {
			q.setParameter("patient", patientUuid);
		}
		List<Object[]> rows = (List<Object[]>) q.setMaxResults(limit).list();
		List<Map<String, Object>> out = new ArrayList<Map<String, Object>>();
		for (Object[] r : rows) {
			Map<String, Object> m = new LinkedHashMap<String, Object>();
			m.put("patient", r[0]);
			m.put("note", r[1]);
			m.put("reviewedBy", r[2]);
			m.put("dateReviewed", r[3]);
			out.add(m);
		}
		return out;
	}
	
	// ---- answers ----
	
	public static Map<String, Object> describe(Match m) {
		Patient p = m.patient;
		Map<String, Object> out = new LinkedHashMap<String, Object>();
		out.put("uuid", p.getUuid());
		out.put("name", p.getPersonName() != null ? p.getPersonName().getFullName() : null);
		out.put("gender", p.getGender());
		out.put("birthdate", p.getBirthdate());
		out.put("birthdateEstimated", p.getBirthdateEstimated());
		out.put("age", p.getAge());
		PatientIdentifier id = p.getPatientIdentifier();
		out.put("identifier", id != null ? id.getIdentifier() : null);
		out.put("identifierType", id != null && id.getIdentifierType() != null ? id.getIdentifierType().getName() : null);
		PersonAttribute phone = p.getAttribute(Context.getPersonService().getPersonAttributeTypeByUuid(PHONE_ATTRIBUTE));
		out.put("phone", phone != null ? mask(phone.getValue()) : null);
		out.put("level", m.level.name());
		out.put("reasons", m.reasons);
		return out;
	}
	
	/** 0803***4567: enough to compare with the patient, not a phone book. */
	static String mask(String phone) {
		String d = phone == null ? "" : phone.replaceAll("\\s", "");
		if (d.length() < 8) {
			return d;
		}
		return d.substring(0, 4) + "***" + d.substring(d.length() - 4);
	}
	
	/** The one-line reason a registration is held, naming the patients to look at. */
	public static String heldMessage(List<Match> matches) {
		List<String> who = new ArrayList<String>();
		for (Match m : matches) {
			if (m.level.compareTo(Level.STRONG) >= 0 && who.size() < 3) {
				Map<String, Object> d = describe(m);
				who.add(d.get("name") + (d.get("identifier") != null ? " (" + d.get("identifier") + ")" : ""));
			}
		}
		return "Possible duplicate patient: " + StringUtils.join(who, ", ")
		        + ". Open the existing patient, or confirm on the registration form that this is a different person.";
	}
}
