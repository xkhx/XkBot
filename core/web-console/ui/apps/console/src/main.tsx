import { StrictMode } from "react";
import { createRoot } from "react-dom/client";
import { QueryClientProvider } from "@tanstack/react-query";
import { RouterProvider } from "@tanstack/react-router";
import "@xkbot/tokens/tokens.css";
import "@xkbot/tokens/base.css";
import { configureApi } from "@/api/client";
import { applyPrefsToDocument } from "@/app/prefs";
import { queryClient } from "@/app/queryClient";
import { router } from "@/app/router";
import { handleUnauthorized } from "@/auth/session";

applyPrefsToDocument();
configureApi({ onUnauthorized: handleUnauthorized });

createRoot(document.getElementById("root")!).render(
  <StrictMode>
    <QueryClientProvider client={queryClient}>
      <RouterProvider router={router} />
    </QueryClientProvider>
  </StrictMode>,
);
