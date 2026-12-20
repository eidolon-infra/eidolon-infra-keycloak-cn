package io.github.gengdapeng.keycloakcn;

import jakarta.ws.rs.core.MultivaluedMap;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import org.keycloak.authentication.AuthenticationFlowContext;
import org.keycloak.authentication.authenticators.util.AuthenticatorUtils;
import org.keycloak.forms.login.LoginFormsProvider;
import org.keycloak.models.UserModel;
import org.keycloak.models.utils.FormMessage;
import org.keycloak.provider.ProviderConfigProperty;
import org.keycloak.storage.StorageId;

public final class PhoneOtpAuthenticator extends BrowserAuthenticator {
    private static final org.jboss.logging.Logger LOG = org.jboss.logging.Logger.getLogger(PhoneOtpAuthenticator.class);
    private static final String NOTE = "cn.otp";

    private record Issued(PhoneOtp.State state, String owner) {}

    private static final String STRING = ProviderConfigProperty.STRING_TYPE;

    @Override public String getId() { return "cn-phone-otp"; }
    @Override public String getDisplayType() { return "CN Phone SMS Login"; }
    @Override public String getHelpText() { return "Authenticates a mainland China number with a CAPTCHA and SMS code."; }

    @Override
    public List<ProviderConfigProperty> getConfigProperties() {
        var properties = new ArrayList<>(super.getConfigProperties());
        properties.addAll(List.of(
                property("phoneAttribute", "Phone user attribute", STRING),
                property("allowRegistration", "Allow registration (true/false)", STRING),
                property("sendCooldownSeconds", "Send cooldown (seconds)", STRING),
                property("otpTtlSeconds", "SMS code lifetime (seconds)", STRING),
                property("maxSendsPerPhoneHour", "Maximum send requests per phone per hour", STRING),
                property("maxSendsPerPhoneDay", "Maximum send requests per phone per day", STRING),
                property("maxSendsPerIp", "Maximum send requests per source IP", STRING),
                property("ipWindowSeconds", "Source IP rolling window (seconds)", STRING),
                property("maxSendsPerIpDay", "Maximum send requests per source IP per day", STRING),
                property("maxAttempts", "Maximum verification attempts", STRING)));
        return List.copyOf(properties);
    }

    @Override
    public void authenticate(AuthenticationFlowContext context) {
        show(context, initialPage(context));
    }

    static SmsPage initialPage(AuthenticationFlowContext context) {
        var settings = settings(context);
        String fixedPhone = fixedUserPhone(context, settings);
        if (fixedPhone != null) {
            return new SmsPage(PhoneAccounts.maskPhone(fixedPhone), null, false, false);
        }
        var issued = load(context);
        return new SmsPage(issued == null ? "" : issued.state().phone(), null, false, false);
    }

    static String fixedUserPhone(AuthenticationFlowContext context, CnSettings settings) {
        var user = context.getUser();
        if (user == null) return null;
        return PhoneAccounts.verifiedPhone(user, settings.get("phoneAttribute", PhoneAccounts.DEFAULT_ATTRIBUTE));
    }

    private void show(AuthenticationFlowContext context, SmsPage page) {
        var form = context.form();
        page.apply(context, form);
        context.challenge(form.createForm("cn-phone-login.ftl"));
    }

    @Override
    public void action(AuthenticationFlowContext context) {
        handleAction(context, page -> show(context, page));
    }

    static void handleAction(AuthenticationFlowContext context, Consumer<SmsPage> htmlChallenge) {
        var form = context.getHttpRequest().getDecodedFormParameters();
        var settings = settings(context);
        String intent = form.getFirst("intent");

        String fixedPhone = fixedUserPhone(context, settings);
        String phone = fixedPhone != null ? fixedPhone : PhoneOtp.normalize(form.getFirst("phone"));
        String displayPhone = fixedPhone != null ? PhoneAccounts.maskPhone(fixedPhone) : (phone == null ? "" : phone);
        boolean confirmed = fixedPhone == null && "true".equals(form.getFirst("confirmRegistration"));
        Consumer<SmsPage> redisplay = CaptchaActionResponse.requested(context, intent)
                ? page -> page.response(context).challenge(context) : htmlChallenge;
        if ("refresh".equals(intent)) {
            redisplay.accept(new SmsPage(displayPhone, null, false, confirmed));
            return;
        }
        if (phone == null) {
            redisplay.accept(new SmsPage("", "cnPhoneInvalid", false, confirmed));
            return;
        }

        try {
            var accounts = new PhoneAccounts(context.getSession(), context.getRealm(),
                    settings.get("phoneAttribute", PhoneAccounts.DEFAULT_ATTRIBUTE));
            String error = "send".equals(intent)
                    ? send(context, settings, accounts, form, phone, fixedPhone != null)
                    : verify(context, settings, accounts, form, phone, confirmed, fixedPhone != null);
            if ("send".equals(intent) || error != null) {
                redisplay.accept(new SmsPage(displayPhone, error, error == null, confirmed));
            }
        } catch (IllegalArgumentException e) {
            redisplay.accept(new SmsPage(displayPhone, "cnSmsUnavailable", false, confirmed));
        }
    }

    private static String send(AuthenticationFlowContext context, CnSettings settings, PhoneAccounts accounts,
                               MultivaluedMap<String, String> form, String phone, boolean fixedUser) {
        var cache = context.getSession().singleUseObjects();
        if (!new LocalCaptchaService(cache).consume(scope(context), form.getFirst("challengeId"), form.getFirst("captcha"))) {
            return "cnCaptchaInvalid";
        }
        var otp = PhoneOtp.forSession(context.getSession());
        String realmId = context.getRealm().getId();
        var quota = PhoneOtp.QuotaPolicy.from(settings);
        var decision = otp.reserveQuota(realmId, phone, context.getConnection().getRemoteAddr(), quota);
        if (decision instanceof PhoneOtp.QuotaResult.Denied) {
            return "cnSendCooldown";
        }
        if (decision instanceof PhoneOtp.QuotaResult.Contended) {
            return "cnSmsUnavailable";
        }

        var reservation = ((PhoneOtp.QuotaResult.Admitted) decision).reservation();
        long cooldownUntil = Instant.now().getEpochSecond() + quota.cooldownSeconds();
        String reason;
        String owner;
        if (fixedUser) {
            var current = context.getUser();
            reason = current != null && eligible(context, current) ? null : "account_unavailable";
            owner = current != null ? current.getId() : "";
        } else {
            var users = accounts.lookup(phone);
            reason = PhoneAccounts.deliveryDenial(users, settings.flag("allowRegistration", false));
            if (reason == null && !users.isEmpty() && !eligible(context, users.getFirst())) reason = "account_unavailable";
            owner = users.size() == 1 ? users.getFirst().getId() : "";
        }
        // Retain identical verification and attempt-limit behavior for suppressed deliveries.
        int ttl = settings.integer("otpTtlSeconds", 300, 1, 900);
        String id = Crypto.randomHex(16);
        String code = PhoneOtp.code();
        var state = otp.create(id, phone, code, ttl, settings.integer("maxAttempts", 5, 1, 10));
        if (reason == null) {
            LoginSmsDelivery.schedule(context.getSession(), realmId, configuration(context),
                    new SmsSender.Message(id, phone, code, "login", ttl), state.expiresAt(), reservation);
        } else {
            LOG.debugf("SMS login delivery suppressed: %s", reason);
        }
        var previous = load(context);
        if (previous != null) otp.invalidate(previous.state());
        stateNotes(context, state, owner);
        context.getAuthenticationSession().setAuthNote(NOTE + ".cooldownUntil", Long.toString(cooldownUntil));
        return null;
    }

    private static String verify(AuthenticationFlowContext context, CnSettings settings, PhoneAccounts accounts,
                                 MultivaluedMap<String, String> form, String phone, boolean confirmed, boolean fixedUser) {
        var issued = load(context);
        if (issued == null || !issued.state().phone().equals(phone)) return "cnOtpRequired";
        String owner = issued.owner();
        boolean allowRegistration = !fixedUser && settings.flag("allowRegistration", false);
        boolean registration = PhoneAccounts.registrationAllowed(allowRegistration, owner, confirmed);
        boolean needsConfirmation = owner.isEmpty() && allowRegistration && !confirmed;

        var otp = PhoneOtp.forSession(context.getSession());
        boolean delivered = LoginSmsDelivery.accepted(context.getSession(), issued.state().id());
        var result = otp.verify(issued.state(), phone, form.getFirst("otp"),
                delivered && !needsConfirmation);
        if (result != PhoneOtp.Result.SUCCESS) {
            return switch (result) {
                case INVALID -> "cnOtpInvalid";
                case LOCKED -> "cnOtpLocked";
                case EXPIRED -> "cnOtpExpired";
                default -> throw new IllegalStateException();
            };
        }
        if (!delivered) return "cnOtpInvalid";
        if (needsConfirmation) return "cnRegistrationConfirm";

        context.getAuthenticationSession().removeAuthNote(NOTE);

        if (registration) {
            // Account creation and self-service binding compete for the same number.
            var store = accounts.store();
            store.lockNumber(phone);
            if (store.occupiedByOther(phone, null)) return "cnPhoneUnavailable";
        }
        var users = accounts.lookup(phone);
        if (users.size() > 1) return "cnPhoneUnavailable";
        UserModel user;
        if (users.isEmpty()) {
            if (!registration) return "cnPhoneUnavailable";
            user = accounts.register(phone);
        } else {
            user = users.getFirst();
            if (!user.getId().equals(owner) || !eligible(context, user)) return "cnPhoneUnavailable";
            if (fixedUser && (context.getUser() == null || !context.getUser().getId().equals(user.getId()))) {
                return "cnPhoneUnavailable";
            }
            if (StorageId.isLocalStorage(owner) && user.getFederationLink() == null
                    && !accounts.store().verifiedLoginOwner(owner, phone)) return "cnPhoneUnavailable";
        }
        context.setUser(user);
        context.success();
        return null;
    }

    private static boolean eligible(AuthenticationFlowContext context, UserModel user) {
        var current = context.getUser();
        return PhoneAccounts.verified(user) && user.isEnabled() && (current == null || current.getId().equals(user.getId()))
                && AuthenticatorUtils.getDisabledByBruteForceEventError(context, user) == null;
    }

    record SmsPage(String phone, String error, boolean sent, boolean confirmed) {
        private String errorField() {
            return switch (error) {
                case "cnPhoneInvalid", "cnPhoneUnavailable" -> "phone";
                case "cnCaptchaInvalid" -> "captcha";
                case "cnOtpRequired", "cnOtpInvalid", "cnOtpLocked", "cnOtpExpired" -> "otp";
                case "cnRegistrationConfirm" -> "confirmRegistration";
                case null, default -> null;
            };
        }

        CaptchaActionResponse response(AuthenticationFlowContext context) {
            var settings = settings(context);
            var captcha = newCaptcha(context, captchaTtl(settings));
            String fixedPhone = fixedUserPhone(context, settings);
            String until = context.getAuthenticationSession().getAuthNote(NOTE + ".cooldownUntil");
            var issued = load(context);
            String comparePhone = fixedPhone != null ? fixedPhone : phone;
            long remaining = until != null && issued != null && issued.state().phone().equals(comparePhone)
                    ? Math.max(0, Long.parseLong(until) - Instant.now().getEpochSecond()) : 0;
            String displayPhone = fixedPhone != null ? PhoneAccounts.maskPhone(fixedPhone) : (phone == null ? "" : phone);
            return new CaptchaActionResponse(captcha.challengeId(), captcha.image(), displayPhone, remaining,
                    error != null ? "error" : sent ? "sent" : "ok", sent ? "cnOtpSent" : error, errorField());
        }

        void apply(AuthenticationFlowContext context, LoginFormsProvider form) {
            var settings = settings(context);
            var data = response(context);
            String fixedPhone = fixedUserPhone(context, settings);
            form.setAttribute("cnCooldownSeconds", data.cooldownSeconds())
                    .setAttribute("cnChallengeId", data.challengeId())
                    .setAttribute("cnCaptchaImage", data.captchaImage())
                    .setAttribute("cnPhone", data.phone())
                    .setAttribute("cnFixedPhoneMasked", fixedPhone != null ? PhoneAccounts.maskPhone(fixedPhone) : "")
                    .setAttribute("cnAllowRegistration", fixedPhone == null && settings.flag("allowRegistration", false))
                    .setAttribute("cnConfirmRegistration", confirmed);
            if (data.field() != null) form.addError(new FormMessage(data.field(), error));
            else if (error != null) form.setError(error);
            else if (sent) form.setSuccess("cnOtpSent");
        }
    }

    static CnSettings settings(AuthenticationFlowContext context) {
        return new CnSettings("sms", configuration(context), context.getRealm());
    }

    private static Issued load(AuthenticationFlowContext context) {
        String note = context.getAuthenticationSession().getAuthNote(NOTE);
        if (note == null) return null;
        String[] fields = note.split(":", 7);
        var state = new PhoneOtp.State(fields[0], fields[1], fields[2], fields[3], Long.parseLong(fields[4]), Integer.parseInt(fields[5]));
        return new Issued(state, fields[6]);
    }

    private static void stateNotes(AuthenticationFlowContext context, PhoneOtp.State state, String owner) {
        String encoded = String.join(":", state.id(), state.phone(), state.salt(), state.hash(),
                Long.toString(state.expiresAt()), Integer.toString(state.maxAttempts()), owner);
        context.getAuthenticationSession().setAuthNote(NOTE, encoded);
    }
}
