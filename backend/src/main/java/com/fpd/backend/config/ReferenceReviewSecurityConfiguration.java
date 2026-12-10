package com.fpd.backend.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfTokenRequestAttributeHandler;

@Configuration
@EnableWebSecurity
public class ReferenceReviewSecurityConfiguration {

	@Bean
	@Order(1)
	SecurityFilterChain referenceReviewSecurityFilterChain(HttpSecurity http) throws Exception {
		http.securityMatcher("/admin/**", "/api/admin/**")
				.authorizeHttpRequests(authorize -> authorize
						.anyRequest().hasRole("REVIEWER"))
				.httpBasic(basic -> basic.realmName("VerifyX Reference Review"))
				.sessionManagement(session -> session
						.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
				.csrf(csrf -> csrf
						.csrfTokenRepository(CookieCsrfTokenRepository.withHttpOnlyFalse())
						.csrfTokenRequestHandler(new CsrfTokenRequestAttributeHandler()));
		return http.build();
	}

	@Bean
	@Order(2)
	SecurityFilterChain applicationSecurityFilterChain(HttpSecurity http) throws Exception {
		http.authorizeHttpRequests(authorize -> authorize.anyRequest().permitAll())
				.csrf(csrf -> csrf.disable());
		return http.build();
	}

	@Bean
	PasswordEncoder referenceReviewerPasswordEncoder() {
		return PasswordEncoderFactories.createDelegatingPasswordEncoder();
	}

	@Bean
	UserDetailsService referenceReviewerUserDetailsService(
			@Value("${VERIFYX_REVIEW_USERNAME:}") String username,
			@Value("${VERIFYX_REVIEW_PASSWORD:}") String password,
			PasswordEncoder passwordEncoder) {
		if (username.isBlank() && password.isBlank()) {
			return new InMemoryUserDetailsManager();
		}
		if (username.isBlank() || password.isBlank()) {
			throw new IllegalStateException(
					"Both VERIFYX_REVIEW_USERNAME and VERIFYX_REVIEW_PASSWORD must be configured.");
		}
		return new InMemoryUserDetailsManager(User.withUsername(username.trim())
				.password(passwordEncoder.encode(password))
				.roles("REVIEWER")
				.build());
	}
}
