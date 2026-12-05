"""Let KiriKiri games open extra windows (dialogs) on Android.

SDL on Android has exactly one native window, so krkr2 fails with
"SDL3: Android only supports one window" as soon as a game opens a second
Window, for example a language picker or a yes/no dialog. With this patch,
on Android, every window after the first one shares the first window's
surface and renderer: it is drawn centred on top of the main picture (scaled
down if it does not fit), with the screen behind dimmed while it is modal,
and touch or mouse input is mapped into its own coordinates. Desktop builds
are unchanged (the extra-window path only runs on Android).
Usage: python3 android_extra_windows.py <krkr2 checkout>
"""
import pathlib
import re
import sys

path = pathlib.Path(sys.argv[1]) / "cpp/core/environ/sdl3/SdlHost.cpp"
src = path.read_text(encoding="utf-8")


def fail(what):
    sys.exit(f"android_extra_windows.py: krkr2 changed, cannot find {what}")


def replace_once(old, new, what):
    global src
    if src.count(old) != 1:
        fail(what)
    src = src.replace(old, new)


# 1. Globals: the first (owning) window and the windows drawn inside it.
replace_once(
    "        Window *modalWindow = nullptr;\n",
    "        Window *modalWindow = nullptr;\n"
    "        // PCPlay: Android extra windows drawn inside the first window.\n"
    "        Window *androidPrimary = nullptr;\n"
    "        std::vector<Window *> guestWindows;\n"
    "        void PcPlayKeepWindow(SDL_Window *) {}\n"
    "        void PcPlayKeepRenderer(SDL_Renderer *) {}\n",
    "modalWindow global")

# 2. Member: the window this one is drawn inside (null for a real window).
replace_once(
    "            TexturePtr texture{ nullptr, SDL_DestroyTexture };\n",
    "            TexturePtr texture{ nullptr, SDL_DestroyTexture };\n"
    "            Window *host = nullptr;  // PCPlay: set for Android extra windows\n",
    "texture member")

# 3. Constructor: share the first window's surface on Android.
replace_once(
    "                SDL_WindowFlags flags = SDL_WINDOW_RESIZABLE |\n",
    "#ifdef __ANDROID__\n"
    "                if(androidPrimary && androidPrimary->Live() &&\n"
    "                   androidPrimary->window && androidPrimary->renderer) {\n"
    "                    host = androidPrimary;\n"
    "                    window = WindowPtr(host->window.get(), PcPlayKeepWindow);\n"
    "                    renderer = RendererPtr(host->renderer.get(),\n"
    "                                           PcPlayKeepRenderer);\n"
    "                    guestWindows.push_back(this);\n"
    "                    SetPaintBoxSize(layerWidth, layerHeight);\n"
    "                    G_CoreLog.info(\"SDL3 Android: extra window drawn inside \"\n"
    "                                   \"the main window\");\n"
    "                    return;\n"
    "                }\n"
    "#endif\n"
    "                SDL_WindowFlags flags = SDL_WINDOW_RESIZABLE |\n",
    "window creation")
replace_once(
    "                check(renderer != nullptr);\n"
    "                SetPaintBoxSize(layerWidth, layerHeight);\n",
    "                check(renderer != nullptr);\n"
    "#ifdef __ANDROID__\n"
    "                if(!androidPrimary)\n"
    "                    androidPrimary = this;\n"
    "#endif\n"
    "                SetPaintBoxSize(layerWidth, layerHeight);\n",
    "renderer creation")

# 4. Calls that would change the shared native window: skip for extra windows.
replace_once(
    "            void BringToFront() override {\n",
    "            void BringToFront() override {\n"
    "                if(host)\n"
    "                    return;\n",
    "BringToFront")
replace_once(
    "            void SetVisible(bool value) override {\n"
    "                if(visible == value)\n"
    "                    return;\n",
    "            void SetVisible(bool value) override {\n"
    "                if(visible == value)\n"
    "                    return;\n"
    "                if(host) {\n"
    "                    UpdateVisibility(value);\n"
    "                    host->dirty = true;\n"
    "                    if(!value && host->Live() && host->GetFormEnabled())\n"
    "                        host->SetFocused(SDL_GetWindowFlags(window.get()) &\n"
    "                                         SDL_WINDOW_INPUT_FOCUS);\n"
    "                    return;\n"
    "                }\n",
    "SetVisible")
replace_once(
    "            void SetCaption(const std::string &value) override {\n",
    "            void SetCaption(const std::string &value) override {\n"
    "                if(host) {\n"
    "                    caption = value;\n"
    "                    return;\n"
    "                }\n",
    "SetCaption")
replace_once(
    "            void SetMinSize(tjs_int w, tjs_int h) override {\n",
    "            void SetMinSize(tjs_int w, tjs_int h) override {\n"
    "                if(host)\n"
    "                    return;\n",
    "SetMinSize")
replace_once(
    "            void SetMaxSize(tjs_int w, tjs_int h) override {\n",
    "            void SetMaxSize(tjs_int w, tjs_int h) override {\n"
    "                if(host)\n"
    "                    return;\n",
    "SetMaxSize")
replace_once(
    "                check(SDL_SetWindowBordered(window.get(), style != bsNone));\n",
    "                if(host) {\n"
    "                    borderStyle = style;\n"
    "                    return;\n"
    "                }\n"
    "                check(SDL_SetWindowBordered(window.get(), style != bsNone));\n",
    "SetBorderStyle")
replace_once(
    "            void SetStayOnTop(bool enabled) override {\n",
    "            void SetStayOnTop(bool enabled) override {\n"
    "                if(host)\n"
    "                    return;\n",
    "SetStayOnTop")
replace_once(
    "            void SetFullScreenMode(bool enabled) override {\n",
    "            void SetFullScreenMode(bool enabled) override {\n"
    "                if(host)\n"
    "                    return;\n",
    "SetFullScreenMode")
replace_once(
    "            bool GetFullScreenMode() const override {\n",
    "            bool GetFullScreenMode() const override {\n"
    "                if(host)\n"
    "                    return false;\n",
    "GetFullScreenMode")
replace_once(
    "            void SetFocusable(bool enabled) override {\n",
    "            void SetFocusable(bool enabled) override {\n"
    "                if(host)\n"
    "                    return;\n",
    "SetFocusable")
replace_once(
    "            void UpdatePresentation() {\n",
    "            void UpdatePresentation() {\n"
    "                if(host) {\n"
    "                    UpdateAttentionPoint();\n"
    "                    return;\n"
    "                }\n",
    "UpdatePresentation")

# 5. Native window events belong to the first window only.
replace_once(
    "                const auto id = SDL_GetWindowID(window.get());\n"
    "                switch(event.type) {\n",
    "                const auto id = SDL_GetWindowID(window.get());\n"
    "                if(host) {\n"
    "                    switch(event.type) {\n"
    "                        case SDL_EVENT_WINDOW_CLOSE_REQUESTED:\n"
    "                        case SDL_EVENT_WINDOW_SHOWN:\n"
    "                        case SDL_EVENT_WINDOW_HIDDEN:\n"
    "                        case SDL_EVENT_WINDOW_RESIZED:\n"
    "                            return;\n"
    "                        default:\n"
    "                            break;\n"
    "                    }\n"
    "                }\n"
    "                switch(event.type) {\n",
    "Handle")

# 6. Map coordinates between the shared surface and the extra window.
n_from = len(re.findall(r"SDL_RenderCoordinatesFromWindow\(\s*renderer\.get\(\),", src))
n_to = len(re.findall(r"SDL_RenderCoordinatesToWindow\(\s*renderer\.get\(\),", src))
if n_from < 2 or n_to < 2:
    fail(f"coordinate conversions ({n_from} from, {n_to} to)")
src = re.sub(r"SDL_RenderCoordinatesFromWindow\(\s*renderer\.get\(\),\s*",
             "PcPlayFromWindow(", src)
src = re.sub(r"SDL_RenderCoordinatesToWindow\(\s*renderer\.get\(\),\s*",
             "PcPlayToWindow(", src)
replace_once(
    "        private:\n"
    "            void UpdatePresentation() {\n",
    "        private:\n"
    "            // PCPlay: where an extra window sits on the main window.\n"
    "            SDL_FRect GuestRect() const {\n"
    "                const float hw = float(std::max(1, host->layerWidth));\n"
    "                const float hh = float(std::max(1, host->layerHeight));\n"
    "                const float gw = float(std::max(1, layerWidth));\n"
    "                const float gh = float(std::max(1, layerHeight));\n"
    "                const float s = std::min({ 1.0f, hw / gw, hh / gh });\n"
    "                return { (hw - gw * s) / 2, (hh - gh * s) / 2, gw * s,\n"
    "                         gh * s };\n"
    "            }\n"
    "            bool PcPlayFromWindow(float x, float y, float *ox,\n"
    "                                  float *oy) const {\n"
    "                if(!SDL_RenderCoordinatesFromWindow(renderer.get(), x, y,\n"
    "                                                    ox, oy))\n"
    "                    return false;\n"
    "                if(host && host->Live()) {\n"
    "                    const auto r = GuestRect();\n"
    "                    const float s = r.w / float(std::max(1, layerWidth));\n"
    "                    *ox = (*ox - r.x) / s;\n"
    "                    *oy = (*oy - r.y) / s;\n"
    "                }\n"
    "                return true;\n"
    "            }\n"
    "            bool PcPlayToWindow(float x, float y, float *ox,\n"
    "                                float *oy) const {\n"
    "                if(host && host->Live()) {\n"
    "                    const auto r = GuestRect();\n"
    "                    const float s = r.w / float(std::max(1, layerWidth));\n"
    "                    x = r.x + x * s;\n"
    "                    y = r.y + y * s;\n"
    "                }\n"
    "                return SDL_RenderCoordinatesToWindow(renderer.get(), x, y,\n"
    "                                                     ox, oy);\n"
    "            }\n"
    "            void UpdatePresentation() {\n",
    "private section")

# 7. Drawing: extra windows are drawn by the first window.
replace_once(
    "                if(!Live() || !visible || minimized || !dirty)\n"
    "                    return;\n",
    "                if(host)\n"
    "                    return;  // PCPlay: drawn by the main window\n"
    "                for(auto *guest : guestWindows)\n"
    "                    if(guest->host == this && std::exchange(guest->dirty, false))\n"
    "                        dirty = true;\n"
    "                if(!Live() || !visible || minimized || !dirty)\n"
    "                    return;\n",
    "Present start")
replace_once(
    "#ifdef __ANDROID__\n"
    "                if(showFps && swap) {\n"
    "                    check(SDL_SetRenderDrawColor(renderer.get(), 0, 0, 0, 255));\n",
    "                for(auto *guest : guestWindows) {\n"
    "                    if(guest->host != this || !guest->Live() ||\n"
    "                       !guest->visible || !guest->texture)\n"
    "                        continue;\n"
    "                    if(guest == modalWindow) {\n"
    "                        SDL_SetRenderDrawBlendMode(renderer.get(),\n"
    "                                                   SDL_BLENDMODE_BLEND);\n"
    "                        SDL_SetRenderDrawColor(renderer.get(), 0, 0, 0, 128);\n"
    "                        SDL_RenderFillRect(renderer.get(), nullptr);\n"
    "                        SDL_SetRenderDrawBlendMode(renderer.get(),\n"
    "                                                   SDL_BLENDMODE_NONE);\n"
    "                    }\n"
    "                    const SDL_FRect guestCrop{\n"
    "                        0, 0,\n"
    "                        float(std::min<unsigned>(guest->layerWidth,\n"
    "                                                 guest->textureWidth)),\n"
    "                        float(std::min<unsigned>(guest->layerHeight,\n"
    "                                                 guest->textureHeight)) };\n"
    "                    const auto guestRect = guest->GuestRect();\n"
    "                    check(SDL_RenderTexture(renderer.get(),\n"
    "                                            guest->texture.get(), &guestCrop,\n"
    "                                            &guestRect));\n"
    "                }\n"
    "#ifdef __ANDROID__\n"
    "                if(showFps && swap) {\n"
    "                    check(SDL_SetRenderDrawColor(renderer.get(), 0, 0, 0, 255));\n",
    "FPS overlay")

# 8. Closing: release shared resources in the right order.
replace_once(
    "            void InvalidateClose() override {\n",
    "            void InvalidateClose() override {\n"
    "                if(host) {\n"
    "                    guestWindows.erase(std::remove(guestWindows.begin(),\n"
    "                                                   guestWindows.end(), this),\n"
    "                                       guestWindows.end());\n"
    "                    if(host->Live())\n"
    "                        host->dirty = true;\n"
    "                } else {\n"
    "                    if(androidPrimary == this)\n"
    "                        androidPrimary = nullptr;\n"
    "                    for(auto *guest : guestWindows)\n"
    "                        if(guest->host == this) {\n"
    "                            for(const auto &video : guest->videos)\n"
    "                                video->picture.reset();\n"
    "                            guest->texture.reset();\n"
    "                        }\n"
    "                }\n",
    "InvalidateClose")

path.write_text(src, encoding="utf-8")
print(f"Patched {path} (Android extra windows)")
