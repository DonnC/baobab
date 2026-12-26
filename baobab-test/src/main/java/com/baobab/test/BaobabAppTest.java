package com.baobab.test;

import com.baobab.server.BaobabServerApplication;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Inherited;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Runs a test class against a real Baobab server in the same JVM: a fresh in-memory H2 database (PostgreSQL mode),
 * the framework's documents and services, and the app under test (its documents, shipped records and Spring beans,
 * found from its {@code baobab-app.json} on the test classpath). Inject {@link BaobabTestClient} to call the REST API
 * as a chosen user, or use {@code com.baobab.core.Baobab} and your own services directly. Nothing touches your
 * workspace or its database. Settings: the {@code baobab-test} profile; override any of them with
 * {@code @SpringBootTest(properties = ...)} on top.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Documented
@Inherited
@SpringBootTest(classes = BaobabServerApplication.class)
@AutoConfigureMockMvc
@ActiveProfiles("baobab-test")
@Import(BaobabAppTestSupport.class)
public @interface BaobabAppTest {
}
