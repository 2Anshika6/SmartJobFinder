package com.jobfinder;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class JobfinderApplication {

    public static void main(String[] args) {
        SpringApplication.run(JobfinderApplication.class, args);
    }

}
