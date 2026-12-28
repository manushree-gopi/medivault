package com.medivault.backend.hospital;

import com.medivault.backend.account.Account;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Service;

import java.util.HashSet;
import java.util.Set;

/**
 * Resolves configured super-admin mobile numbers from the SUPER_ADMIN_MOBILES environment variable.
 * Checks account membership without any default admins and never logs the configured list.
 */
@Service
public class SuperAdminService {

	private final Set<String> superAdminMobiles;

	public SuperAdminService(Environment environment) {
		this.superAdminMobiles = parseMobiles(readConfiguredMobiles(environment));
	}

	/**
	 * Returns true when the given account's mobile is present in SUPER_ADMIN_MOBILES.
	 */
	public boolean isSuperAdmin(Account account) {
		return account != null && account.getMobile() != null && superAdminMobiles.contains(account.getMobile());
	}

	private static String readConfiguredMobiles(Environment environment) {
		String configured = null;
		try {
			configured = environment.getProperty("app.super-admin.mobiles");
		} catch (IllegalArgumentException ex) {
			configured = null;
		}
		if (configured == null || configured.isBlank()) {
			configured = environment.getProperty("SUPER_ADMIN_MOBILES");
		}
		return configured;
	}

	private static Set<String> parseMobiles(String rawMobiles) {
		if (rawMobiles == null || rawMobiles.isBlank()) {
			return Set.of();
		}
		Set<String> mobiles = new HashSet<>();
		for (String entry : rawMobiles.split(",")) {
			String trimmed = entry.trim();
			if (!trimmed.isEmpty()) {
				mobiles.add(trimmed);
			}
		}
		return Set.copyOf(mobiles);
	}

	@Override
	public String toString() {
		return "SuperAdminService[redacted]";
	}

}
