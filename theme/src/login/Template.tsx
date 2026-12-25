import { useEffect, type ReactNode } from "react";
import { Globe, RotateCcw } from "lucide-react";
import type { TemplateProps } from "keycloakify/login/TemplateProps";
import { useInitialize } from "keycloakify/login/Template.useInitialize";
import { useSetClassName } from "keycloakify/tools/useSetClassName";
import { Button } from "@/components/ui/button";
import { Select, SelectContent, SelectGroup, SelectItem, SelectTrigger, SelectValue } from "@/components/ui/select";
import { BrandPanel, productName } from "./Brand";
import { Notice } from "./Fields";
import { methodsFor } from "./Methods";
import { isOperations, type KcContext } from "./KcContext";
import type { I18n } from "./i18n";

export function FormHeading({ title, description }: { title: ReactNode; description?: ReactNode }) {
    return (
        <header className="flex flex-col gap-2">
            <h1 id="kc-page-title" className="text-[1.75rem] leading-tight font-semibold tracking-tight">{title}</h1>
            {description && <p className="text-sm leading-relaxed text-muted-foreground">{description}</p>}
        </header>
    );
}

export default function Template({
    kcContext: ctx,
    i18n,
    children,
    headerNode,
    loginAction,
    documentTitle,
    bodyClassName,
    displayRequiredFields,
    displayMessage = true,
    displayInfo,
    infoNode,
    socialProvidersNode,
}: TemplateProps<KcContext, I18n> & { loginAction?: string }) {
    const { url, auth, message } = ctx;
    const { msg, msgStr, currentLanguage, enabledLanguages } = i18n;
    const operations = isOperations(ctx);
    const consoleName = msgStr(operations ? "operationsConsole" : "developerConsole");
    useEffect(() => {
        document.title = documentTitle ?? `${productName} · ${consoleName}`;
        document.documentElement.lang = currentLanguage.languageTag;
        document.documentElement.dir = ctx.locale?.rtl ? "rtl" : "ltr";
        const media = matchMedia("(prefers-color-scheme: dark)");
        const sync = () => document.documentElement.classList.toggle("dark", media.matches);
        sync();
        media.addEventListener("change", sync);
        return () => media.removeEventListener("change", sync);
    }, [documentTitle, consoleName, currentLanguage.languageTag, ctx.locale?.rtl]);
    useSetClassName({ qualifiedName: "body", className: bodyClassName ?? "" });
    const { isReadyToRender } = useInitialize({
        kcContext: ctx,
        doUseDefaultCss: false,
    });
    if (!isReadyToRender) return null;
    const methods = methodsFor(ctx);
    return (
        <div className="login-layout" data-operations={operations || undefined}>
            <BrandPanel operations={operations} resourcesPath={url.resourcesPath} i18n={i18n} />
            <main className="work">
                {enabledLanguages.length > 1 && (
                    <div className="flex justify-end">
                        <Select value={currentLanguage.languageTag} onValueChange={(tag) => {
                            const lang = enabledLanguages.find((item) => item.languageTag === tag);
                            if (lang) location.assign(lang.href);
                        }}>
                            <SelectTrigger size="sm" aria-label={msgStr("languages")}>
                                <Globe />
                                <SelectValue />
                            </SelectTrigger>
                            <SelectContent position="popper" align="end">
                                <SelectGroup>
                                    {enabledLanguages.map((lang) => (
                                        <SelectItem key={lang.languageTag} value={lang.languageTag}>
                                            {lang.languageTag === "zh-CN" ? "中文 (简体)" : lang.label}
                                        </SelectItem>
                                    ))}
                                </SelectGroup>
                            </SelectContent>
                        </Select>
                    </div>
                )}
                <div className="panel-wrap">
                    <div className="panel">
                        {headerNode && <FormHeading title={headerNode} />}
                        {displayRequiredFields && (
                            <span className="text-xs text-muted-foreground">* {msg("requiredFields")}</span>
                        )}
                        {auth?.showUsername && !auth.showResetCredentials && (
                            <div className="flex items-center justify-center gap-2" id="kc-username">
                                <span id="kc-attempted-username">{auth.attemptedUsername}</span>
                                <Button asChild variant="ghost" size="icon-sm">
                                    <a id="reset-login" href={url.loginRestartFlowUrl} aria-label={msgStr("restartLoginTooltip")}>
                                        <RotateCcw />
                                    </a>
                                </Button>
                            </div>
                        )}
                        {displayMessage && message && (message.type !== "warning" || !ctx.isAppInitiatedAction) && (
                            <Notice {...message} />
                        )}
                        {methods && <form id="cn-switch-method" hidden method="post" action={loginAction ?? url.loginAction} />}
                        {children}
                        {auth?.showTryAnotherWayLink && (methods?.more ?? true) && (
                            <form action={loginAction ?? url.loginAction} method="post" className="text-center">
                                <Button variant="link" name="tryAnotherWay" value="on">{msg("doTryAnotherWay")}</Button>
                            </form>
                        )}
                        {socialProvidersNode}
                        {displayInfo && <div id="kc-info" className="text-center text-sm text-muted-foreground">{infoNode}</div>}
                    </div>
                </div>
            </main>
        </div>
    );
}
