package com.baobab.server.notification;

import com.baobab.core.notification.ChannelSettings;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.mail.javamail.JavaMailSenderImpl;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class SmtpEmailChannelTest {

    @ParameterizedTest
    @CsvSource({"ssl, smtps, 465", "starttls, smtp, 587", "none, smtp, 587"})
    void timeoutsAreSetForTheProtocolInUse(String security, String protocol, int port) {
        JavaMailSenderImpl sender = (JavaMailSenderImpl) SmtpEmailChannel.smtp(new ChannelSettings("mail",
                Map.of("host", "smtp.example.com", "security", security, "username", "apikey"), "secret"));

        assertThat(sender.getProtocol()).isEqualTo(protocol);
        assertThat(sender.getPort()).isEqualTo(port);
        assertThat(sender.getJavaMailProperties())
                .containsEntry("mail." + protocol + ".auth", "true")
                .containsEntry("mail." + protocol + ".connectiontimeout", "10000")
                .containsEntry("mail." + protocol + ".timeout", "20000")
                .containsEntry("mail." + protocol + ".writetimeout", "20000");
    }
}
