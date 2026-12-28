package kz.dlp.notifications;

import java.util.Properties;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.util.StringUtils;

/**
 * Connection rules of the SMTP sender. Every connection has timeouts, so a slow server cannot hold a notice. With a
 * user name (a real server such as Gmail, from {@code .env}) the sender logs in only over STARTTLS with a checked
 * certificate; without one (Mailpit on the stand's machine) it sends no credentials at all.
 */
@Configuration(proxyBeanMethods = false)
class SmtpSettings {

    static final String TIMEOUT_MILLIS = "10000";

    @Bean
    static BeanPostProcessor smtpConnectionRules() {
        return new BeanPostProcessor() {
            @Override
            public Object postProcessBeforeInitialization(Object bean, String beanName) {
                if (bean instanceof JavaMailSenderImpl sender) {
                    apply(sender);
                }
                return bean;
            }
        };
    }

    static void apply(JavaMailSenderImpl sender) {
        Properties properties = sender.getJavaMailProperties();
        properties.putIfAbsent("mail.smtp.connectiontimeout", TIMEOUT_MILLIS);
        properties.putIfAbsent("mail.smtp.timeout", TIMEOUT_MILLIS);
        properties.putIfAbsent("mail.smtp.writetimeout", TIMEOUT_MILLIS);
        if (StringUtils.hasText(sender.getUsername())) {
            properties.put("mail.smtp.auth", "true");
            properties.put("mail.smtp.starttls.enable", "true");
            properties.put("mail.smtp.starttls.required", "true");
            properties.put("mail.smtp.ssl.checkserveridentity", "true");
        } else {
            sender.setUsername(null);
            sender.setPassword(null);
        }
    }
}
