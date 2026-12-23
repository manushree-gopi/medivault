package com.medivault.backend.hospital;

import com.medivault.backend.account.Account;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.context.PropertyPlaceholderAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Unit and context tests for SuperAdminService parsing and empty-default behavior.
 * Verifies unset/blank lists deny all accounts and comma-separated mobiles are trimmed cleanly.
 */
class SuperAdminServiceTest {

	private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
		.withConfiguration(AutoConfigurations.of(PropertyPlaceholderAutoConfiguration.class))
		.withUserConfiguration(SuperAdminService.class);

	@Test
	void startsWithNoSuperAdminsWhenEnvVarIsUnsetOrEmpty() {
		contextRunner
			.withPropertyValues("app.super-admin.mobiles=${SUPER_ADMIN_MOBILES:}")
			.run(context -> {
				assertThat(context).hasNotFailed();
				SuperAdminService service = context.getBean(SuperAdminService.class);
				assertThat(service.isSuperAdmin(account("9999999999"))).isFalse();
				assertThat(service.isSuperAdmin(null)).isFalse();
			});

		contextRunner
			.withPropertyValues(
				"app.super-admin.mobiles=${SUPER_ADMIN_MOBILES:}",
				"SUPER_ADMIN_MOBILES=   ,  "
			)
			.run(context -> {
				assertThat(context).hasNotFailed();
				SuperAdminService service = context.getBean(SuperAdminService.class);
				assertThat(service.isSuperAdmin(account("9999999999"))).isFalse();
				assertThat(service.isSuperAdmin(account(""))).isFalse();
			});
	}

	@Test
	void parsesCommaSeparatedMobilesAndRedactsToString() {
		contextRunner
			.withPropertyValues(
				"app.super-admin.mobiles=${SUPER_ADMIN_MOBILES:}",
				"SUPER_ADMIN_MOBILES= 9999999991 , 9999999992 ,, "
			)
			.run(context -> {
				assertThat(context).hasNotFailed();
				SuperAdminService service = context.getBean(SuperAdminService.class);
				assertThat(service.isSuperAdmin(account("9999999991"))).isTrue();
				assertThat(service.isSuperAdmin(account("9999999992"))).isTrue();
				assertThat(service.isSuperAdmin(account("9999999993"))).isFalse();
				assertThat(service.toString())
					.doesNotContain("9999999991")
					.doesNotContain("9999999992");
			});
	}

	private static Account account(String mobile) {
		Account account = new Account();
		account.setMobile(mobile);
		return account;
	}

}
