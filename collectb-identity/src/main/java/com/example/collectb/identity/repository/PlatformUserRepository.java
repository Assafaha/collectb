package com.example.collectb.identity.repository;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.example.collectb.identity.entity.PlatformUser;

/** Spring Data repository for {@link PlatformUser}. */
public interface PlatformUserRepository extends JpaRepository<PlatformUser, UUID> {

	/** Emails identify a person regardless of how they are capitalised, so every lookup ignores case. */
	@Query("select u from PlatformUser u where lower(u.email) = lower(:email)")
	Optional<PlatformUser> findByEmail(@Param("email") String email);
}
