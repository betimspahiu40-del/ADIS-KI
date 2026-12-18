import { loadLanguage } from "./uiLanguage";

// Some component labels are declared at module scope.
void loadLanguage().then(() => import("./main"));
