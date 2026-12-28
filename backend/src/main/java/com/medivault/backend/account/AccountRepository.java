package com.medivault.backend.account;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

/**
 * Spring Data repository for internal persistence operations on accounts.
 */
public interface AccountRepository extends JpaRepository<Account, UUID> {

	Optional<Account> findByMobile(String mobile);

}
