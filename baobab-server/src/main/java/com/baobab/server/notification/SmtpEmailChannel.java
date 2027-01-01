package com.baobab.server.notification;

import com.baobab.core.exception.BaobabNotificationException;
import com.baobab.core.notification.BaobabNotificationChannel;
import com.baobab.core.notification.ChannelAttachment;
import com.baobab.core.notification.ChannelMessage;
import com.baobab.core.notification.ChannelSettings;
import com.baobab.core.notification.DeliveryResult;
import com.baobab.core.notification.NotificationAddress;
import jakarta.mail.internet.AddressException;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.annotation.Order;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.mail.MailAuthenticationException;
import org.springframework.mail.MailParseException;
import org.springframework.mail.MailPreparationException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.Properties;

/**
 * Email over SMTP. Settings: {@code host}, {@code port} (587), {@code security} ({@code starttls}, {@code ssl} or
 * {@code none}), {@code username}, {@code from}, optional {@code from_name} and {@code reply_to}; the channel's Secret
 * is the SMTP password.
 */
/** Listed first among email providers, so a new channel starts on plain SMTP. */
@Component
@Order(0)
public class SmtpEmailChannel implements BaobabNotificationChannel {

    /** Builds the mail sender for a channel's settings; replaceable in tests. */
    public interface MailSenders {
        JavaMailSender create(ChannelSettings settings);
    }

    private final MailSenders senders;
    private final OutboundHttp outbound;

    @Autowired
    public SmtpEmailChannel(ObjectProvider<MailSenders> senders,
            ObjectProvider<OutboundHttp> outbound) {
        this.senders = senders.getIfAvailable(() -> SmtpEmailChannel::smtp);
        this.outbound = outbound.getIfAvailable();
    }

    public SmtpEmailChannel(ObjectProvider<MailSenders> senders) {
        this.senders = senders.getIfAvailable(() -> SmtpEmailChannel::smtp);
        this.outbound = null;
    }

    @Override public String type() { return "email"; }
    @Override public String provider() { return "smtp"; }
    @Override public String label() { return "SMTP"; }
    @Override public String settingsExample() {
        return """
                {
                  "host": "smtp.example.com",
                  "port": 587,
                  "security": "starttls",
                  "username": "apikey",
                  "from": "noreply@example.com",
                  "from_name": "Baobab"
                }""";
    }
    @Override public NotificationAddress address() { return NotificationAddress.EMAIL; }
    @Override public boolean html() { return true; }
    @Override public boolean attachments() { return true; }

    @Override
    public DeliveryResult send(ChannelMessage message, ChannelSettings settings) throws Exception {
        String from = settings.required("from");
        // The same address rule as webhooks: no private or local mail servers unless the site allows them.
        if (outbound != null) outbound.requirePublicHost(settings.required("host"));
        JavaMailSender sender = senders.create(settings);
        MimeMessage mime = sender.createMimeMessage();
        try {
            MimeMessageHelper helper = new MimeMessageHelper(mime, true, StandardCharsets.UTF_8.name());
            String fromName = settings.text("from_name");
            helper.setFrom(fromName == null ? new InternetAddress(from) : new InternetAddress(from, fromName, StandardCharsets.UTF_8.name()));
            helper.setTo(new InternetAddress(message.address(), true));
            if (settings.text("reply_to") != null) helper.setReplyTo(settings.text("reply_to"));
            helper.setSubject(message.subject() == null ? "" : message.subject());
            String text = message.text() == null ? "" : message.text();
            if (message.body() == null || message.body().isBlank()) helper.setText(text, false);
            else helper.setText(text, message.body());
            for (ChannelAttachment file : message.attachments()) {
                helper.addAttachment(file.fileName(), new ByteArrayResource(file.content()), file.contentType());
            }
        } catch (AddressException invalid) {
            throw new BaobabNotificationException(BaobabNotificationException.Reason.REJECTED,
                    "Not a valid email address: " + message.address(), invalid);
        }
        try {
            sender.send(mime);
        } catch (MailAuthenticationException refused) {
            throw new BaobabNotificationException(BaobabNotificationException.Reason.INVALID_SETTINGS,
                    "The SMTP server refused the username or password.", refused);
        } catch (MailParseException | MailPreparationException invalid) {
            throw new BaobabNotificationException(BaobabNotificationException.Reason.REJECTED, invalid.getMessage(), invalid);
        }
        return DeliveryResult.sent(mime.getMessageID());
    }

    static JavaMailSender smtp(ChannelSettings settings) {
        JavaMailSenderImpl sender = new JavaMailSenderImpl();
        String security = settings.text("security", "starttls").toLowerCase();
        sender.setHost(settings.required("host"));
        sender.setPort(settings.number("port", "ssl".equals(security) ? 465 : 587));
        sender.setUsername(settings.text("username"));
        sender.setPassword(settings.secret());
        sender.setDefaultEncoding(StandardCharsets.UTF_8.name());
        Properties properties = sender.getJavaMailProperties();
        // Mail reads each setting under the protocol in use, so SSL ignores anything set for plain smtp.
        String protocol = "ssl".equals(security) ? "smtps" : "smtp";
        sender.setProtocol(protocol);
        properties.put("mail." + protocol + ".auth", String.valueOf(settings.text("username") != null));
        properties.put("mail." + protocol + ".connectiontimeout", "10000");
        properties.put("mail." + protocol + ".timeout", "20000");
        properties.put("mail." + protocol + ".writetimeout", "20000");
        switch (security) {
            case "ssl" -> {
                properties.put("mail.smtps.ssl.checkserveridentity", "true");
            }
            case "none" -> { }
            case "starttls" -> {
                properties.put("mail.smtp.starttls.enable", "true");
                properties.put("mail.smtp.starttls.required", "true");
                properties.put("mail.smtp.ssl.checkserveridentity", "true");
            }
            default -> throw new BaobabNotificationException(BaobabNotificationException.Reason.INVALID_SETTINGS,
                    "security must be starttls, ssl or none.");
        }
        return sender;
    }
}
