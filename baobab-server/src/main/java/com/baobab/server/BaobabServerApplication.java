package com.baobab.server;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication(scanBasePackages = "com.baobab")
public class BaobabServerApplication {

    public static void main(String[] args) {
        SpringApplication.run(BaobabServerApplication.class, args);
    }
}

