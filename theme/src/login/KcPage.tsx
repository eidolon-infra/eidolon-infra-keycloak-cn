import { lazy } from "react";
import DefaultPage from "keycloakify/login/DefaultPage";
import { useI18n } from "./i18n";
import Template from "./Template";
import { isOperations, type KcContext } from "./KcContext";
import Login from "./pages/Login";
import CnPhoneLogin from "./pages/CnPhoneLogin";
import CnLocalCaptcha from "./pages/CnLocalCaptcha";
import LoginUpdatePassword from "./pages/LoginUpdatePassword";
import { WalletLogin, CredentialOffer } from "./pages/Wallet";

const UserProfileFormFields = lazy(() => import("keycloakify/login/UserProfileFormFields"));

export default function KcPage({ kcContext }: { kcContext: KcContext }) {
    const { i18n } = useI18n({ kcContext });
    if (i18n.isFetchingTranslations) return null;
    // Registration is disabled by the staff realm. Never offer customer enrollment on this surface.
    if (isOperations(kcContext) && (kcContext.pageId === "register.ftl" || kcContext.pageId === "cn-phone-login.ftl"
        || (kcContext.pageId === "login.ftl" && kcContext.cnPasswordDisabled))) {
        return (
            <Template kcContext={kcContext} i18n={i18n} doUseDefaultCss={false} headerNode={i18n.msg("staffSignIn")}>
                <p>{i18n.msg("staffOnly")}</p>
            </Template>
        );
    }
    switch (kcContext.pageId) {
        case "login.ftl":
            return <Login {...{ kcContext, i18n }} />;
        case "cn-phone-login.ftl":
            return <CnPhoneLogin {...{ kcContext, i18n }} />;
        case "cn-local-captcha.ftl":
            return <CnLocalCaptcha {...{ kcContext, i18n }} />;
        case "login-update-password.ftl":
            return <LoginUpdatePassword {...{ kcContext, i18n }} />;
        case "login-oid4vp.ftl":
            return <WalletLogin {...{ kcContext, i18n }} />;
        case "oid4vc-credential-offer.ftl":
            return <CredentialOffer {...{ kcContext, i18n }} />;
        default:
            return (
                <DefaultPage
                    kcContext={kcContext}
                    i18n={i18n}
                    Template={Template}
                    doUseDefaultCss={false}
                    UserProfileFormFields={UserProfileFormFields}
                    doMakeUserConfirmPassword
                />
            );
    }
}
