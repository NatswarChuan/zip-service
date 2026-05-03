package com.example.filetransfer.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.box.sdkgen.box.developertokenauth.BoxDeveloperTokenAuth;
import com.box.sdkgen.client.BoxClient;

@Configuration
public class BoxConfig {

    @Value("${box.developer-token}")
    private String developerToken;

    @Bean
    public BoxClient boxClient() {
        // Sử dụng BoxDeveloperTokenAuth để xác thực bằng Developer Token
        BoxDeveloperTokenAuth auth = new BoxDeveloperTokenAuth(developerToken);
        return new BoxClient(auth);
    }
}
