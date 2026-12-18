package com.medivault.backend.hello;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * REST controller exposing the public backend liveness greeting endpoint.
 */
@RestController
@RequestMapping("/api")
public class HelloController {

	/**
	 * Returns a JSON payload confirming the MediVault API is running.
	 */
	@GetMapping("/hello")
	public HelloResponse hello() {
		return new HelloResponse("MediVault is alive");
	}

}
