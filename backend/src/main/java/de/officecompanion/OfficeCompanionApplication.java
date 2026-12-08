package de.officecompanion;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class OfficeCompanionApplication {

    public static void main(String[] args) {
        SpringApplication.run(OfficeCompanionApplication.class, args);
    }
}
