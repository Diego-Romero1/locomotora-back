package com.locomotora.demo;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

// Usa la base local: sin tareas ni recalculo de kcal para no cambiar sus datos.
@SpringBootTest(properties = {"locomotora.jobs.enabled=false", "locomotora.energy.backfill-on-startup=false"})
class DemoApplicationTests {

	@Test
	void contextLoads() {
	}

}
