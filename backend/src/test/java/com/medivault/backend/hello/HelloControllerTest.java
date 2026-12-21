package com.medivault.backend.hello;

import com.medivault.backend.security.SecurityConfig;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * MockMvc slice tests verifying the public /api/hello endpoint and its security allowance.
 */
@WebMvcTest(HelloController.class)
@Import(SecurityConfig.class)
@TestPropertySource(properties = "app.jwt.secret=test-jwt-secret-at-least-32-bytes-long")
class HelloControllerTest {

	@Autowired
	private MockMvc mockMvc;

	@Test
	void helloEndpointReturnsAliveMessage() throws Exception {
		mockMvc.perform(get("/api/hello"))
			.andExpect(status().isOk())
			.andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
			.andExpect(jsonPath("$.message").value("MediVault is alive"));
	}

}
