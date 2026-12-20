import { useState } from "react";
import { ShieldCheck } from "lucide-react";
import type { I18n } from "./i18n";

type Brand = Partial<Record<"name" | "subtitle" | "systemName" | "logoUrl" | "backgroundUrl", string>>;

export function BrandPanel({
    loginUrl,
    resourcesPath,
    i18n,
}: {
    loginUrl?: string;
    resourcesPath: string;
    i18n: I18n;
}) {
    // Branding is the bundled artwork until the platform supplies its own (the branding endpoint was removed).
    const brand: Brand = {};
    const [background, setBackground] = useState(false);
    const [logo, setLogo] = useState(false);
    return (
        <aside className={"hero relative isolate flex min-w-0 flex-col justify-between gap-4 overflow-hidden bg-muted p-6 text-white wrap-anywhere lg:p-10" + (background ? " has-background" : "")}>
            <img
                id={background ? undefined : "brand-background"}
                className="absolute inset-0 -z-20 h-full w-full object-cover grayscale"
                src={resourcesPath + "/dist/illustration.svg"}
                alt=""
                referrerPolicy="no-referrer"
            />
            {brand.backgroundUrl && (
                <img
                    id={background ? "brand-background" : undefined}
                    className="absolute inset-0 -z-20 h-full w-full object-cover"
                    hidden={!background}
                    src={brand.backgroundUrl}
                    onLoad={() => setBackground(true)}
                    onError={() => setBackground(false)}
                    alt=""
                    referrerPolicy="no-referrer"
                />
            )}
            <div className="absolute inset-0 -z-10 bg-black/65 lg:bg-transparent lg:bg-linear-to-b lg:from-black/75 lg:via-transparent lg:to-black/80" />
            <div className="relative flex items-center gap-2.5 font-medium">
                <span
                    id="brand-mark"
                    className="grid size-6 shrink-0 place-items-center overflow-hidden rounded-md bg-primary text-primary-foreground"
                >
                    {!logo && <ShieldCheck className="size-4" />}
                    {brand.logoUrl && (
                        <img
                            src={brand.logoUrl}
                            alt=""
                            referrerPolicy="no-referrer"
                            hidden={!logo}
                            className="size-full object-contain"
                            onLoad={() => setLogo(true)}
                            onError={() => setLogo(false)}
                        />
                    )}
                </span>
                <span id="brand-system">{brand.systemName ?? i18n.msgStr("cnSystem")}</span>
            </div>
            <div className="relative flex flex-col gap-1">
                <h2 id="brand-name" className="text-xl font-semibold lg:text-4xl">{brand.name ?? i18n.msgStr("cnBrandName")}</h2>
                <p id="brand-subtitle" className="text-sm">{brand.subtitle ?? i18n.msgStr("cnBrandSubtitle")}</p>
            </div>
        </aside>
    );
}
