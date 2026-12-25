import { ShieldCheck } from "lucide-react";
import type { I18n } from "./i18n";

// Eidolon alone is the whole family of products, so pages always give this one's full name.
export const productName = "Eidolon Infra";

export function BrandPanel({ resourcesPath, operations, i18n }: {
    resourcesPath: string;
    operations: boolean;
    i18n: I18n;
}) {
    return (
        <aside className="hero">
            <div className="brand">
                <img id="brand-mark" width="32" height="32" src={resourcesPath + "/dist/mark.svg"} alt="" />
                <span id="brand-system">{productName}</span>
            </div>
            <img id="brand-background" src={resourcesPath + "/dist/illustration.svg"} alt="" />
            <div>
                <div id="brand-name">
                    {operations && <ShieldCheck aria-hidden="true" />}
                    {i18n.msgStr(operations ? "operationsConsole" : "developerConsole")}
                </div>
                <p id="brand-subtitle">{i18n.msgStr(operations ? "operationsSummary" : "developerSummary")}</p>
            </div>
        </aside>
    );
}
