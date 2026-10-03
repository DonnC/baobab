package com.baobab.server;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication(scanBasePackages = "com.baobab", exclude =
        org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration.class)
public class BaobabServerApplication {

    public static void main(String[] args) {
        SpringApplication.run(BaobabServerApplication.class, args);
    }
}

