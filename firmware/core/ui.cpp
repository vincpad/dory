#include "ui.h"

#include <algorithm>
#include <cstdio>

#include "dates.h"
#include "icons.h"
#include "qrcodegen.h"
#include "sounds.h"

namespace farouk {

using namespace fonts;

constexpr int W = Canvas::kWidth;
constexpr int kTop = 44;       // below the status bar
constexpr int kBottom = 734;   // footer line
constexpr uint32_t kUndoMs = 5000;
constexpr uint32_t kMaxRecordMs = 120000;
constexpr uint32_t kPushToTalkMs = 2000;  // BOOT released after this: send
constexpr Color B = Color::Black;
constexpr Color Wh = Color::White;

// --- Drawing helpers ---------------------------------------------------------

namespace draw {

void statusBar(Canvas& c, const std::string& title, const Status& st) {
    std::string right;
    if (!st.time.empty()) right = st.time;
    auto add = [&](const std::string& part) { right += right.empty() ? part : " · " + part; };
    add(st.online ? "Wi-Fi" : "hors ligne");
    if (st.battery >= 0) add(std::to_string(st.battery) + (st.charging ? " % en charge" : " %"));
    // The time in bold, the rest regular; the title takes what is left.
    int x = 462 - Canvas::textWidth(right, r16);
    c.text(18, 28, Canvas::ellipsize(title, b20, std::min(300, x - 18 - 12)), b20, B);
    if (!st.time.empty()) {
        int tw = c.text(x, 28, st.time, b15, B);
        c.text(x + tw, 28, right.substr(st.time.size()), r16, B);
    } else {
        c.text(x, 28, right, r16, B);
    }
    c.hline(0, 42, W, 2, B);
}

// A QR code of the text, black on white with its quiet zone, centred on cx
// from y; scale = pixels per module. Returns its height (0 if too long).
int qr(Canvas& c, const std::string& text, int cx, int y, int scale) {
    constexpr int kMaxVersion = 10;
    static uint8_t code[qrcodegen_BUFFER_LEN_FOR_VERSION(kMaxVersion)];
    static uint8_t temp[qrcodegen_BUFFER_LEN_FOR_VERSION(kMaxVersion)];
    if (!qrcodegen_encodeText(text.c_str(), temp, code, qrcodegen_Ecc_MEDIUM, 1, kMaxVersion, qrcodegen_Mask_AUTO,
                              true))
        return 0;
    int n = qrcodegen_getSize(code), quiet = 4 * scale, side = n * scale + 2 * quiet;
    int x0 = cx - side / 2;
    c.fillRect(x0, y, side, side, Wh);
    for (int my = 0; my < n; my++)
        for (int mx = 0; mx < n; mx++)
            if (qrcodegen_getModule(code, mx, my)) c.fillRect(x0 + quiet + mx * scale, y + quiet + my * scale, scale, scale, B);
    return side;
}

void footer(Canvas& c, const std::string& line1, const std::string& line2) {
    c.hline(0, kBottom, W, 2, B);
    c.text(18, 760, line1, r16, B);
    c.text(18, 784, line2, r16, B);
}

void checkbox(Canvas& c, int x, int y, int size, Color col) { c.rect(x, y, size, size, 3, col); }

std::string upper(std::string_view s) {
    static const char* pairs[][2] = {{"à", "À"}, {"â", "Â"}, {"ä", "Ä"}, {"ç", "Ç"}, {"é", "É"}, {"è", "È"},
                                     {"ê", "Ê"}, {"ë", "Ë"}, {"î", "Î"}, {"ï", "Ï"}, {"ô", "Ô"}, {"ö", "Ö"},
                                     {"ù", "Ù"}, {"û", "Û"}, {"ü", "Ü"}, {"œ", "Œ"}};
    std::string out;
    for (size_t i = 0; i < s.size();) {
        size_t start = i;
        uint32_t cp = nextCodepoint(s, i);
        std::string_view ch = s.substr(start, i - start);
        if (cp < 0x80) {
            out += static_cast<char>(cp >= 'a' && cp <= 'z' ? cp - 32 : cp);
            continue;
        }
        bool done = false;
        for (auto& p : pairs)
            if (ch == p[0]) {
                out += p[1];
                done = true;
                break;
            }
        if (!done) out += ch;
    }
    return out;
}

}  // namespace draw

namespace {

std::string meta(const Task& t, const std::string& today, bool showToday) {
    std::string out;
    auto add = [&](const std::string& part) {
        if (!part.empty()) out += out.empty() ? part : " · " + part;
    };
    std::string due;
    if (t.dueDate < today) due = "! " + dates::formatDue(t.dueDate, today);
    else if (t.dueDate != today || showToday) due = dates::formatDue(t.dueDate, today);
    if (!t.dueTime.empty()) due += due.empty() ? t.dueTime : " " + t.dueTime;
    if (t.recurring) due += due.empty() ? "↻" : " ↻";
    add(due);
    if (!t.parent.empty()) add(t.parent + " ›");
    add(t.project);
    return out;
}

std::string plural(int n, const char* one, const char* many) {
    return std::to_string(n) + " " + (n > 1 ? many : one);
}

// « ▶ Aspirateur · 60 % » while a sound plays, else `idle`.
std::string soundLine(Services& sv, const std::string& idle) {
    int p = sv.playingSound();
    if (p < 0) return idle;
    auto list = sv.soundList();
    std::string name = p < static_cast<int>(list.size()) ? list[p].name : "Son";
    return "▶ " + name + " · " + std::to_string(sv.volume()) + " %";
}

// A list row: either a section heading or a task.
struct Row {
    std::string heading;
    const Task* task = nullptr;
};

// --- Message ----------------------------------------------------------------

class MessageView : public View {
public:
    MessageView(std::string title, std::string body) : title_(std::move(title)), body_(std::move(body)) {}
    void render(Canvas& c, Shell& s) override {
        draw::statusBar(c, title_, s.status());
        int y = 140;
        for (auto& l : Canvas::wrap(body_, r22, 420, 10)) {
            c.text(30, y, l, r22, B);
            y += 34;
        }
        draw::footer(c, "● ou BOOT : fermer", "");
    }
    void handle(Event e, Shell& s) override {
        if ((e.key == Key::Ok || e.key == Key::Back) && e.press == Press::Short) s.pop();
    }
    bool dismissOnDictation() const override { return true; }

private:
    std::string title_, body_;
};

// --- Choice menus (actions, priority) -----------------------------------------

struct Choice {
    std::string label;
    std::function<void(Shell&)> run;
};

class MenuView : public View {
public:
    MenuView(std::string title, std::string subtitle, std::vector<Choice> choices, std::string bar = "Tâches")
        : title_(std::move(title)), subtitle_(std::move(subtitle)), choices_(std::move(choices)), bar_(std::move(bar)) {}

    void render(Canvas& c, Shell& s) override {
        draw::statusBar(c, bar_, s.status());
        int h = 110 + static_cast<int>(choices_.size()) * 52 + 20;
        int y0 = std::max(70, (kTop + kBottom - h) / 2);
        c.fillRoundRect(30, y0, 420, h, 14, Wh);
        c.roundRect(30, y0, 420, h, 14, 3, B);
        c.text(54, y0 + 42, Canvas::ellipsize(title_, b22, 372), b22, B);
        c.text(54, y0 + 68, Canvas::ellipsize(subtitle_, r16, 372), r16, B);
        c.hline(54, y0 + 82, 372, 2, B);
        for (size_t i = 0; i < choices_.size(); i++) {
            int top = y0 + 94 + static_cast<int>(i) * 52;
            bool sel = static_cast<int>(i) == selected_;
            if (sel) c.fillRoundRect(42, top, 396, 50, 8, B);
            c.text(66, top + 33, choices_[i].label, sel ? b22 : r22, sel ? Wh : B);
        }
        draw::footer(c, "▲▼ Choisir · ● Valider", "BOOT : fermer");
    }

    void handle(Event e, Shell& s) override {
        int n = static_cast<int>(choices_.size());
        if (e.key == Key::Up && e.press != Press::Long) {
            selected_ = (selected_ + n - 1) % n;
            s.markPartial();
        } else if (e.key == Key::Down && e.press != Press::Long) {
            selected_ = (selected_ + 1) % n;
            s.markPartial();
        } else if (e.key == Key::Ok && e.press == Press::Short) {
            auto run = choices_[selected_].run;
            s.pop();
            run(s);
        } else if (e.key == Key::Back && e.press == Press::Short) {
            s.pop();
        }
    }

private:
    std::string title_, subtitle_;
    std::vector<Choice> choices_;
    std::string bar_;
    int selected_ = 0;
};

// --- Dictation --------------------------------------------------------------

std::unique_ptr<View> retryingView(VoiceResult kept, size_t shown);

class ValidationView : public View {
public:
    explicit ValidationView(VoiceResult r, int lost = 0) : result_(std::move(r)), lost_(lost) {}

    void render(Canvas& c, Shell& s) override {
        int n = static_cast<int>(result_.drafts.size());
        draw::statusBar(c, n == 0 ? "Aucune tâche comprise" : plural(n, "tâche comprise", "tâches comprises"),
                        s.status());
        c.dashedRect(14, 58, 452, 96, 2, 5, 4, B);
        std::string heard = result_.transcript.empty() ? "(rien entendu)" : "« " + result_.transcript + " »";
        int y = 84;
        for (auto& l : Canvas::wrap(heard, i16, 420, 3)) {
            c.text(30, y, l, i16, B);
            y += 24;
        }
        const std::string& today = s.data().date;
        // Rows: the tasks, then « renvoyer » when passages were lost; the
        // list scrolls to keep the selection on screen (5 rows).
        constexpr int kRows = 5;
        int rows = n + (lost_ > 0 ? 1 : 0);
        int first = std::clamp(selected_ - (kRows - 1), 0, std::max(0, rows - kRows));
        int top = 170;
        for (int i = first; i < rows && i < first + kRows; i++, top += 70) {
            bool sel = i == selected_;
            if (sel) c.fillRoundRect(8, top, 464, 66, 8, B);
            Color fg = sel ? Wh : B;
            if (i == n) {  // lost passages
                c.text(24, top + 29, "⟳ " + plural(lost_, "passage non analysé", "passages non analysés"),
                       sel ? b22 : r22, fg);
                c.text(24, top + 54, "● pour le renvoyer au serveur", r16, fg);
                continue;
            }
            const Draft& d = result_.drafts[i];
            c.text(24, top + 29, Canvas::ellipsize(d.title, sel ? b22 : r22, 430), sel ? b22 : r22, fg);
            std::string m;
            auto add = [&](const std::string& part) {
                if (!part.empty()) m += m.empty() ? part : " · " + part;
            };
            std::string due = d.dueDate.empty() ? "" : dates::formatDue(d.dueDate, today);
            if (!d.dueTime.empty()) due += due.empty() ? d.dueTime : " " + d.dueTime;
            add(due);
            add(s.data().projectName(d.projectId));
            if (d.priority < 4) add("P" + std::to_string(d.priority));
            c.text(24, top + 54, Canvas::ellipsize(m, r16, 430), r16, fg);
        }
        bool onRetry = selected_ == n && lost_ > 0;
        if (n > 0 || onRetry) {
            c.fillRoundRect(14, 560, 452, 64, 10, B);
            c.textCenter(240, 600, onRetry ? "● Renvoyer" : "● Tout enregistrer", b22, Wh);
        }
        c.roundRect(14, 638, 452, 64, 10, 3, B);
        c.textCenter(240, 678, n > 0 ? "BOOT : annuler" : "BOOT : fermer", r22, B);
        draw::footer(c, n > 0 ? "▲▼ Choisir · ● long : retirer cette tâche" : (rows > 0 ? "▲▼ Choisir" : ""),
                     "BOOT maintenu : redicter");
    }

    void handle(Event e, Shell& s) override {
        int n = static_cast<int>(result_.drafts.size());
        int rows = n + (lost_ > 0 ? 1 : 0);
        bool onRetry = selected_ == n && lost_ > 0;
        if (e.key == Key::Up && rows > 0 && e.press != Press::Long) {
            selected_ = (selected_ + rows - 1) % rows;
            s.markPartial();
        } else if (e.key == Key::Down && rows > 0 && e.press != Press::Long) {
            selected_ = (selected_ + 1) % rows;
            s.markPartial();
        } else if (e.key == Key::Ok && e.press == Press::Long && selected_ < n) {
            result_.drafts.erase(result_.drafts.begin() + selected_);
            selected_ = std::min(selected_, std::max(0, rows - 2));
            s.markPartial();
        } else if (e.key == Key::Ok && e.press == Press::Short && onRetry) {
            size_t shown = s.services().dictation().result.drafts.size();
            if (s.services().retryDictation()) {
                s.replace(retryingView(result_, shown));
            } else {  // nothing kept any more
                lost_ = 0;
                selected_ = 0;
                s.markPartial();
            }
        } else if (e.key == Key::Ok && e.press == Press::Short && n > 0) {
            bool ok = s.services().createTasks(result_.drafts, result_.transcript);
            s.pop();
            if (!ok) {
                s.push(std::make_unique<MessageView>("Dictée",
                                                     "Les tâches n'ont pas pu être enregistrées. Réessayez "
                                                     "quand l'écran est connecté."));
            }
        } else if (e.key == Key::Back && e.press == Press::Short) {
            s.pop();
        }
    }

    bool dismissOnDictation() const override { return true; }

private:
    VoiceResult result_;
    int lost_ = 0;
    int selected_ = 0;
};

// No passage could be analyzed: the audio stays on the device until the next
// dictation, ● sends it again.
class DictationFailedView : public View {
public:
    explicit DictationFailedView(std::string reason) : reason_(std::move(reason)) {}
    void render(Canvas& c, Shell& s) override {
        draw::statusBar(c, "Dictée non analysée", s.status());
        int y = 140;
        for (auto& l : Canvas::wrap(reason_ + " La dictée reste sur l'écran jusqu'à la prochaine : vous pouvez la renvoyer.",
                                    r22, 420, 10)) {
            c.text(30, y, l, r22, B);
            y += 34;
        }
        c.fillRoundRect(14, 560, 452, 64, 10, B);
        c.textCenter(240, 600, "● Réessayer", b22, Wh);
        c.roundRect(14, 638, 452, 64, 10, 3, B);
        c.textCenter(240, 678, "BOOT : abandonner", r22, B);
        draw::footer(c, "", "BOOT maintenu : redicter");
    }
    void handle(Event e, Shell& s) override;
    bool dismissOnDictation() const override { return true; }

private:
    std::string reason_;
};

// After the recording: waits for the last passages, then the validation.
// A retry from the validation keeps its tasks (kept) and adds the new ones
// (the dictation's tasks past the shown first).
class AnalyzingView : public View {
public:
    AnalyzingView() = default;
    AnalyzingView(VoiceResult kept, size_t shown) : kept_(std::move(kept)), shown_(shown), retry_(true) {}
    void render(Canvas& c, Shell& s) override {
        draw::statusBar(c, "Dictée", s.status());
        icons::micDisc(c, 240, 270, 90);
        c.textCenter(240, 430, "Analyse…", b34, B);
        Dictation d = s.services().dictation();
        int n = static_cast<int>(d.result.drafts.size());
        c.textCenter(240, 470, n > 0 ? plural(n, "tâche comprise", "tâches comprises") + " pour l'instant"
                                     : std::string("Envoi au serveur Farouk"),
                     r18, B);
        draw::footer(c, "Quelques secondes…", "");
    }
    void handle(Event, Shell&) override {}

    void tick(uint32_t, Shell& s) override {
        Dictation d = s.services().dictation();
        if (!d.done) return;
        VoiceResult r = finalResult(d);
        if (retry_) {
            VoiceResult merged = std::move(kept_);
            for (size_t i = shown_; i < d.result.drafts.size(); i++) merged.drafts.push_back(d.result.drafts[i]);
            merged.transcript = d.result.transcript;
            merged.status = "ok";
            s.replace(std::make_unique<ValidationView>(std::move(merged), d.lost));
        } else if (r.status == "ok") {
            s.replace(std::make_unique<ValidationView>(std::move(r), d.lost));
        } else {
            s.replace(std::make_unique<DictationFailedView>(r.status.empty()   ? "Pas de connexion au serveur Farouk."
                                                            : r.error == "quota" ? "Quota d'analyse atteint."
                                                                                 : "Analyse impossible pour l'instant."));
        }
    }

    bool keepAwake() const override { return true; }
    bool dictation() const override { return true; }

private:
    VoiceResult kept_;
    size_t shown_ = 0;
    bool retry_ = false;
};

std::unique_ptr<View> retryingView(VoiceResult kept, size_t shown) {
    return std::make_unique<AnalyzingView>(std::move(kept), shown);
}

void DictationFailedView::handle(Event e, Shell& s) {
    if (e.key == Key::Ok && e.press == Press::Short) {
        if (s.services().retryDictation()) s.replace(std::make_unique<AnalyzingView>());
        else s.pop();
    } else if (e.key == Key::Back && e.press == Press::Short) {
        s.pop();
    }
}

// Started by BOOT held (0.4 s), then records without holding: a press on BOOT
// or ● ends it (or releasing BOOT after holding it 2 s, push-to-talk), ● long
// cancels. Lists the tasks of each finished passage (sent at every pause)
// while the user keeps talking.
class ListeningView : public View {
public:
    void render(Canvas& c, Shell& s) override {
        draw::statusBar(c, "Dictée", s.status());
        icons::micDisc(c, 240, 140, 64);
        c.textCenter(240, 252, "J'écoute…", b34, B);
        uint32_t ms = s.services().recordingMs();
        char buf[24];
        std::snprintf(buf, sizeof buf, "%u:%02u / %u:00", static_cast<unsigned>(ms / 60000),
                      static_cast<unsigned>((ms / 1000) % 60), static_cast<unsigned>(kMaxRecordMs / 60000));
        c.textCenter(240, 288, buf, r24, B);
        c.roundRect(90, 306, 300, 24, 12, 3, B);
        int level = std::clamp(s.services().recordingLevel(), 0, 100);
        if (level > 0) c.fillRoundRect(94, 310, std::max(16, 292 * level / 100), 16, 8, B);

        Dictation d = s.services().dictation();
        const auto& drafts = d.result.drafts;
        int n = static_cast<int>(drafts.size());
        if (n == 0 && d.pending == 0 && d.lost == 0) {
            c.textCenter(240, 420, "Plusieurs tâches d'un coup :", r18, B);
            c.textCenter(240, 446, "une petite pause entre chacune,", i16, B);
            c.textCenter(240, 470, "elles s'affichent au fil de l'eau", i16, B);
        } else {
            c.text(14, 380, n == 0 ? "Compris" : plural(n, "tâche comprise", "tâches comprises"), b20, B);
            c.hline(14, 392, 452, 2, B);
            // The latest tasks, at most kRows (the list grows downwards).
            constexpr int kRows = 7;
            int first = std::max(0, n - kRows);
            int y = 430;
            if (first > 0) {
                c.text(24, y, "… et " + std::to_string(first) + " de plus", i16, B);
                y += 38;
            }
            for (int i = first; i < n; i++, y += 38) {
                c.fillCircle(26, y - 8, 4, B);
                c.text(40, y, Canvas::ellipsize(drafts[i].title, r22, 420), r22, B);
            }
            if (d.pending > 0) c.text(24, y, "⟳ analyse en cours…", i16, B);
            else if (d.lost > 0) c.text(24, y, plural(d.lost, "passage non analysé", "passages non analysés"), i16, B);
        }
        draw::footer(c, "BOOT ou ● : terminer", "● long : annuler");
    }

    void handle(Event e, Shell& s) override {
        if (e.key == Key::Ok && e.press == Press::Long) {
            s.services().cancelRecording();
            s.pop();
        } else if ((e.key == Key::Ok || e.key == Key::Back) && e.press == Press::Short) {
            finish(s);
        } else if (e.key == Key::Back && e.press == Press::HoldEnd && s.services().recordingMs() >= kPushToTalkMs) {
            finish(s);  // held all along: released to send
        }
    }

    void tick(uint32_t nowMs, Shell& s) override {
        if (s.services().recordingMs() >= kMaxRecordMs) {
            finish(s);
            return;
        }
        // New tasks at once; timer and level about once a second (partial).
        Dictation d = s.services().dictation();
        size_t seen = d.result.drafts.size() * 1000 + d.pending * 10 + d.lost;
        if (seen != seen_ || nowMs - lastDraw_ >= 1000) {
            seen_ = seen;
            lastDraw_ = nowMs;
            s.markPartial();
        }
    }

    bool keepAwake() const override { return true; }
    bool dictation() const override { return true; }

private:
    void finish(Shell& s) {
        s.services().stopRecording();  // sends the last passage
        s.replace(std::make_unique<AnalyzingView>());
    }

    uint32_t lastDraw_ = 0;
    size_t seen_ = 0;
};

// --- Tasks ------------------------------------------------------------------

class TasksView : public View {
public:
    void render(Canvas& c, Shell& s) override {
        draw::statusBar(c, "Tâches", s.status());
        // Tabs.
        const char* tabs[] = {"Aujourd'hui", "À venir"};
        int x = 18;
        for (int i = 0; i < 2; i++) {
            bool active = i == tab_;
            const Font& f = active ? b20 : r18;
            int w = c.text(x, 76, tabs[i], f, B);
            if (active) c.hline(x, 84, w, 3, B);
            if (focusTabs_ && active) c.roundRect(x - 8, 52, w + 16, 40, 8, 2, B);
            x += w + 28;
        }
        std::string spaceName = "Tous";
        for (auto& sp : s.data().spaces)
            if (sp.id == s.services().space()) spaceName = sp.name;
        c.textRight(462, 76, spaceName, r16, B);

        build(s);
        const int listTop = 96;
        const int listBottom = s.bannerActive() ? 662 : kBottom - 6;
        if (!s.services().paired()) {
            int y = 160;
            for (auto& l : Canvas::wrap("Associez l'écran à votre compte : menu d'apps → Réglages → Associer à Farouk.",
                                        r22, 420, 6)) {
                c.text(30, y, l, r22, B);
                y += 34;
            }
        } else if (!s.data().valid) {
            c.textCenter(240, 200, "Chargement…", r22, B);
        } else if (taskCount_ == 0) {
            c.textCenter(240, 200, tab_ == 0 ? "Rien pour aujourd'hui." : "Rien de prévu cette semaine.", r22, B);
        }

        // Scroll so that the selection is visible.
        int sel = selectedRow();
        if (sel >= 0) {
            if (sel < first_) first_ = sel;
            while (true) {
                int y = listTop;
                for (int i = first_; i <= sel; i++) y += height(rows_[i]);
                if (y <= listBottom || first_ >= sel) break;
                first_++;
            }
            // Keep the heading of the first visible task.
            if (first_ > 0 && rows_[first_ - 1].task == nullptr && first_ - 1 <= sel) {
                int y = listTop;
                for (int i = first_ - 1; i <= sel; i++) y += height(rows_[i]);
                if (y <= listBottom) first_--;
            }
        }
        int y = listTop;
        int i = first_;
        for (; i < static_cast<int>(rows_.size()); i++) {
            const Row& r = rows_[i];
            int h = height(r);
            if (y + h > listBottom) break;
            if (!r.task) {
                c.text(18, y + 24, r.heading, b15, B, 1);
            } else {
                bool selRow = !focusTabs_ && i == sel;
                if (selRow) c.fillRoundRect(8, y, 464, 64, 8, B);
                Color fg = selRow ? Wh : B;
                draw::checkbox(c, 22, y + 19, 24, fg);
                const Font& tf = selRow ? b22 : r22;
                c.text(62, y + 28, Canvas::ellipsize(r.task->title, tf, 400), tf, fg);
                c.text(62, y + 52, Canvas::ellipsize(meta(*r.task, s.data().date, tab_ == 1), r16, 400), r16, fg);
            }
            y += h;
        }
        int below = 0;
        for (; i < static_cast<int>(rows_.size()); i++)
            if (rows_[i].task) below++;
        if (below > 0 && !s.bannerActive()) c.textRight(462, kBottom - 10, "▼ " + std::to_string(below) + " de plus", r16, B);

        if (s.bannerActive()) {
            c.fillRoundRect(8, 668, 464, 54, 10, Wh);
            c.roundRect(8, 668, 464, 54, 10, 2, B);
            int bw = Canvas::textWidth("BOOT : annuler", b15);
            c.text(24, 701, Canvas::ellipsize(s.banner(), r18, 420 - bw - 16), r18, B);
            c.textRight(456, 701, "BOOT : annuler", b15, B);
        }
        draw::footer(c, focusTabs_ ? "● Vue suivante · ● long : espace affiché · ▼ Liste"
                                   : "▲▼ Choisir · ● Terminer · ● long : actions",
                     "BOOT : retour · BOOT maintenu : dicter");
    }

    void handle(Event e, Shell& s) override {
        build(s);
        bool move = e.press == Press::Short || e.press == Press::Repeat;
        if (e.key == Key::Back && e.press == Press::Short) {
            if (s.bannerActive()) {
                s.deferred("", nullptr, "");  // cancel
                s.markPartial();
            } else {
                s.home();
            }
            return;
        }
        if (focusTabs_) {
            if (e.key == Key::Down && move) {
                focusTabs_ = false;
                s.markPartial();
            } else if (e.key == Key::Ok && e.press == Press::Short) {
                tab_ = 1 - tab_;
                selected_ = 0;
                first_ = 0;
                s.markFull();
            } else if (e.key == Key::Ok && e.press == Press::Long) {
                cycleSpace(s);
            }
            return;
        }
        if (e.key == Key::Up && move) {
            if (selected_ == 0) focusTabs_ = true; else selected_--;
            s.markPartial();
        } else if (e.key == Key::Down && move) {
            if (selected_ + 1 < taskCount_) {
                selected_++;
                s.markPartial();
            }
        } else if (e.key == Key::Ok && e.press == Press::Short) {
            if (const Task* t = selectedTask()) complete(s, *t);
        } else if (e.key == Key::Ok && e.press == Press::Long) {
            if (const Task* t = selectedTask()) actions(s, *t);
        }
    }

private:
    void build(Shell& s) {
        rows_.clear();
        const TodayData& d = s.data();
        auto visible = [&](const std::vector<Task>& v) {
            std::vector<const Task*> out;
            for (auto& t : v)
                if (!s.hidden(t.id)) out.push_back(&t);
            return out;
        };
        auto section = [&](const std::string& title, const std::vector<const Task*>& v) {
            if (v.empty()) return;
            rows_.push_back({draw::upper(title) + " · " + std::to_string(v.size()), nullptr});
            for (auto* t : v) rows_.push_back({"", t});
        };
        if (tab_ == 0) {
            section("En retard", visible(d.overdue));
            section("Aujourd'hui", visible(d.today));
        } else {
            auto up = visible(d.upcoming);
            std::string day;
            for (size_t i = 0; i < up.size(); i++) {
                if (up[i]->dueDate != day) {
                    day = up[i]->dueDate;
                    rows_.push_back({draw::upper(dates::dayHeading(day, d.date)), nullptr});
                }
                rows_.push_back({"", up[i]});
            }
        }
        taskCount_ = 0;
        for (auto& r : rows_)
            if (r.task) taskCount_++;
        if (selected_ >= taskCount_) selected_ = std::max(0, taskCount_ - 1);
    }

    static int height(const Row& r) { return r.task ? 70 : 40; }

    int selectedRow() const {
        int n = 0;
        for (int i = 0; i < static_cast<int>(rows_.size()); i++)
            if (rows_[i].task && n++ == selected_) return i;
        return -1;
    }

    const Task* selectedTask() const {
        int r = selectedRow();
        return r < 0 ? nullptr : rows_[r].task;
    }

    void complete(Shell& s, const Task& t) {
        Task copy = t;
        s.deferred("✓ « " + t.title + " » terminée", [&s, copy] {
            if (s.services().completeTask(copy)) s.removeTask(copy.id);
        }, t.id);
        s.markPartial();
    }

    void actions(Shell& s, const Task& t) {
        Task copy = t;
        const std::string& today = s.data().date;
        std::string sub = dates::formatDue(t.dueDate, today) + (t.project.empty() ? "" : " · " + t.project) + " · P" +
                          std::to_string(t.priority);
        std::vector<Choice> choices = {
            {"✓  Terminer", [this, copy](Shell& sh) { complete(sh, copy); }},
            {"→  Reporter à demain",
             [copy](Shell& sh) {
                 if (sh.services().postpone(copy, dates::addDays(sh.data().date, 1))) sh.removeTask(copy.id);
             }},
            {"→  Reporter à lundi",
             [copy](Shell& sh) {
                 if (sh.services().postpone(copy, dates::nextMonday(sh.data().date))) sh.removeTask(copy.id);
             }},
            {"!   Priorité…", [copy](Shell& sh) { priority(sh, copy); }},
            {"×  Supprimer",
             [copy](Shell& sh) {
                 sh.deferred("« " + copy.title + " » supprimée", [&sh, copy] {
                     if (sh.services().deleteTask(copy)) sh.removeTask(copy.id);
                 }, copy.id);
             }},
        };
        s.push(std::make_unique<MenuView>(t.title, sub, std::move(choices)));
    }

    static void priority(Shell& s, const Task& t) {
        static const char* names[] = {"", "P1 — urgente", "P2 — haute", "P3 — moyenne", "P4 — normale"};
        std::vector<Choice> choices;
        for (int p = 1; p <= 4; p++) {
            std::string label = std::string(names[p]) + (p == t.priority ? "  ✓" : "");
            Task copy = t;
            choices.push_back({label, [copy, p](Shell& sh) {
                                   if (sh.services().setPriority(copy, p)) {
                                       for (auto* v : {&sh.data().overdue, &sh.data().today, &sh.data().upcoming})
                                           for (auto& task : *v)
                                               if (task.id == copy.id) task.priority = p;
                                   }
                               }});
        }
        s.push(std::make_unique<MenuView>(t.title, "Priorité", std::move(choices)));
    }

    void cycleSpace(Shell& s) {
        const auto& spaces = s.data().spaces;
        std::string cur = s.services().space();
        size_t idx = 0;  // 0 = every space
        for (size_t i = 0; i < spaces.size(); i++)
            if (spaces[i].id == cur) idx = i + 1;
        idx = (idx + 1) % (spaces.size() + 1);
        s.services().setSpace(idx == 0 ? "" : spaces[idx - 1].id);
        selected_ = 0;
        first_ = 0;
        s.markFull();
    }

    std::vector<Row> rows_;
    int tab_ = 0, selected_ = 0, first_ = 0, taskCount_ = 0;
    bool focusTabs_ = false;
};

// --- Settings and pairing ---------------------------------------------------------

class PairingView : public View {
public:
    void render(Canvas& c, Shell& s) override {
        draw::statusBar(c, "Associer à Farouk", s.status());
        if (state_ == 0 && code_.empty()) {
            c.textCenter(240, 300, "Demande d'un code…", r22, B);
        } else if (state_ == 1) {
            c.textCenter(240, 300, "Associé !", b34, B);
            c.textCenter(240, 350, "Vos tâches arrivent.", r22, B);
        } else if (state_ < 0 || code_.empty()) {
            int y = 260;
            for (auto& l : Canvas::wrap("Impossible d'obtenir un code. Vérifiez le Wi-Fi et l'adresse du serveur, "
                                        "puis réessayez.", r22, 420, 6)) {
                c.text(30, y, l, r22, B);
                y += 34;
            }
        } else {
            c.text(30, 120, "Code à saisir dans Farouk :", r22, B);
            std::string shown = code_.size() == 6 ? code_.substr(0, 3) + "-" + code_.substr(3) : code_;
            c.textCenter(240, 250, shown, b58, B);
            int y = 340;
            for (auto& l : Canvas::wrap("Sur le web : Réglages → Écrans e-ink, saisissez ce code puis « Associer ». "
                                        "Il expire dans 10 minutes.", r22, 420, 6)) {
                c.text(30, y, l, r22, B);
                y += 34;
            }
        }
        draw::footer(c, state_ == 1 ? "● ou BOOT : terminer" : "", "BOOT : annuler");
    }

    void handle(Event e, Shell& s) override {
        if (e.press != Press::Short) return;
        if (e.key == Key::Back || (e.key == Key::Ok && state_ != 0)) s.pop();
    }

    void tick(uint32_t nowMs, Shell& s) override {
        if (!started_) {
            started_ = true;
            s.later([this, &s] {
                code_ = s.services().startPairing();
                if (code_.empty()) state_ = -1;
                lastPoll_ = s.now();
                s.markFull();
            });
            return;
        }
        if (state_ != 0 || code_.empty() || nowMs - lastPoll_ < 3000) return;
        lastPoll_ = nowMs;
        int r = s.services().pollPairing();
        if (r != 0) {
            state_ = r;
            s.markFull();
        }
    }

    bool keepAwake() const override { return state_ == 0; }

private:
    bool started_ = false;
    std::string code_;
    int state_ = 0;
    uint32_t lastPoll_ = 0;
};

// A simple vertical list of entries with a subtitle (settings, launcher).
struct Entry {
    std::string name, subtitle;
    void (*icon)(Canvas&, int, int, Color) = nullptr;
    bool available = true;
};

void drawEntries(Canvas& c, const std::vector<Entry>& entries, int selected, int top, int step) {
    for (size_t i = 0; i < entries.size(); i++) {
        int y = top + static_cast<int>(i) * step;
        bool sel = static_cast<int>(i) == selected;
        if (sel) c.fillRoundRect(10, y, 460, step - 6, 10, B);
        Color fg = sel ? Wh : B;
        int tx = 30;
        if (entries[i].icon) {
            entries[i].icon(c, 30, y + (step - 6 - 40) / 2, fg);
            tx = 90;
        }
        const Font& nf = sel ? b24 : r24;
        if (entries[i].subtitle.empty()) {
            c.text(tx, y + (step - 6) / 2 + 9, entries[i].name, nf, fg);
        } else {
            c.text(tx, y + 37, entries[i].name, nf, fg);
            c.text(tx, y + 64, Canvas::ellipsize(entries[i].subtitle, r16, 450 - tx), r16, fg);
        }
    }
}

// Firmware update from the Farouk server (Réglages → Mise à jour). The platform
// works in the background; tick() polls its state and redraws on a change.
class UpdateView : public View {
public:
    void render(Canvas& c, Shell& s) override {
        draw::statusBar(c, "Mise à jour", s.status());
        auto& sv = s.services();
        state_ = sv.updateState();
        c.text(30, 120, "Version installée", r18, B);
        c.text(30, 156, Canvas::ellipsize(sv.version(), b24, 420), b24, B);
        c.hline(30, 180, 420, 2, B);
        std::string title, body, line1 = "● Rechercher · BOOT : retour";
        switch (state_.phase) {
            case UpdateState::Idle:
            case UpdateState::Checking:
                title = "Recherche…";
                body = "Le serveur Farouk est interrogé.";
                line1 = "BOOT : retour";
                break;
            case UpdateState::UpToDate:
                title = "Farouk est à jour";
                body = "Le serveur ne propose pas d'autre version.";
                break;
            case UpdateState::Available:
                title = "Version disponible";
                body = state_.version + " (" + megabytes(state_.size) +
                       "). L'écran redémarre après l'installation ; en cas de problème au démarrage, "
                       "il revient à la version actuelle.";
                line1 = "● Installer · BOOT : retour";
                break;
            case UpdateState::Downloading:
                title = "Installation…";
                body = state_.version + " · ne pas débrancher";
                line1 = "";
                break;
            case UpdateState::Installed:
                title = "Installée";
                body = "Redémarrage sur " + state_.version + "…";
                line1 = "";
                break;
            case UpdateState::Failed:
                title = "Échec";
                body = state_.error;
                line1 = "● Réessayer · BOOT : retour";
                break;
        }
        c.text(30, 240, title, b24, B);
        int y = 280;
        for (auto& l : Canvas::wrap(body, r22, 420, 8)) {
            c.text(30, y, l, r22, B);
            y += 34;
        }
        if (state_.phase == UpdateState::Downloading) {
            int p = std::clamp(state_.percent, 0, 100);
            c.roundRect(30, y + 20, 420, 30, 15, 3, B);
            if (p > 0) c.fillRoundRect(35, y + 25, std::max(20, 410 * p / 100), 20, 10, B);
            c.textRight(450, y + 84, std::to_string(p) + " %", r22, B);
        }
        draw::footer(c, line1, "");
    }

    void handle(Event e, Shell& s) override {
        auto phase = s.services().updateState().phase;
        bool busy = phase == UpdateState::Checking || phase == UpdateState::Downloading ||
                    phase == UpdateState::Installed;
        if (e.key == Key::Back && e.press == Press::Short && !busy) {
            s.pop();
        } else if (e.key == Key::Ok && e.press == Press::Short && !busy) {
            if (phase == UpdateState::Available) s.services().installUpdate();
            else s.services().checkUpdate();
            polled_ = s.services().updateState();
            s.markPartial();
        }
    }

    void tick(uint32_t nowMs, Shell& s) override {
        if (!started_) {
            started_ = true;
            s.services().checkUpdate();
            polled_ = s.services().updateState();
        }
        if (nowMs - lastPoll_ < 500) return;
        lastPoll_ = nowMs;
        UpdateState now = s.services().updateState();
        // The progress bar moves by 5 % steps: fewer refreshes.
        if (now.phase == UpdateState::Downloading && state_.phase == UpdateState::Downloading &&
            now.percent / 5 == state_.percent / 5)
            return;
        polled_ = now;
        if (!(now == state_)) s.markPartial();
        // state_ is what the panel shows: restart once « Redémarrage » is on it.
        if (state_.phase == UpdateState::Installed && !restarting_) {
            restarting_ = true;  // the « Redémarrage » frame is on the panel
            s.later([&s] { s.services().restart(); });
        }
    }

    bool keepAwake() const override {
        return polled_.phase == UpdateState::Checking || polled_.phase == UpdateState::Downloading ||
               polled_.phase == UpdateState::Installed;
    }
    bool dictation() const override { return true; }  // no dictation here

private:
    static std::string megabytes(int bytes) {
        int tenths = (bytes + 52428) / 104858;  // 0.1 MB, rounded
        return std::to_string(tenths / 10) + "," + std::to_string(tenths % 10) + " Mo";
    }
    UpdateState state_, polled_;  // shown on the panel, last read
    bool started_ = false, restarting_ = false;
    uint32_t lastPoll_ = 0;
};

// Wi-Fi and server from a phone: the device opens an access point with a
// setup page; this screen shows how to join it, then the result.
class SetupView : public View {
public:
    void render(Canvas& c, Shell& s) override {
        draw::statusBar(c, "Wi-Fi et serveur", s.status());
        const SetupState& st = state_;
        auto para = [&](const std::string& text, int y, const Font& f = r22, int lines = 6) {
            int step = &f == &r22 ? 34 : 28;
            for (auto& l : Canvas::wrap(text, f, 420, lines)) {
                c.text(30, y, l, f, B);
                y += step;
            }
            return y;
        };
        if (st.phase == SetupState::Off) {
            c.textCenter(240, 300, "Ouverture du point d'accès…", r22, B);
            draw::footer(c, "", "BOOT : annuler");
            return;
        }
        if (st.phase == SetupState::Connecting) {
            icons::wave(c, 240 - 24, 220, B);
            int y = para("Connexion au Wi-Fi « " + st.wifi + " », puis au serveur…", 320);
            para("Quelques secondes.", y + 10, r18);
            draw::footer(c, "", "BOOT : annuler");
            return;
        }
        if (st.phase == SetupState::Done) {
            c.textCenter(240, 200, "C'est réglé !", b34, B);
            int y = para("Wi-Fi : " + st.wifi, 280);
            y = para("Serveur : " + st.server, y + 6, r18, 3);
            para(s.services().paired() ? "L'écran reste associé à votre compte."
                                       : "Étape suivante : associer l'écran à votre compte Farouk.",
                 y + 24);
            draw::footer(c, s.services().paired() ? "● Terminer" : "● Associer", "");
            return;
        }
        // Waiting, Joined or Failed: how to reach the setup page.
        c.text(30, 82, "1. Scannez avec l'appareil photo :", r22, B);
        int side = draw::qr(c, setup::wifiQr(st.apName, st.apPassword), 240, 96, 6);
        int y = 96 + side + 30;
        c.textCenter(240, y, "ou rejoignez le Wi-Fi", r18, B);
        c.textCenter(240, y + 32, st.apName, b24, B);
        c.textCenter(240, y + 62, "mot de passe " + st.apPassword, r22, B);
        y += 104;
        y = para("2. La page de réglage s'ouvre ; sinon, allez sur " + st.address, y, r18, 3);
        if (st.phase == SetupState::Joined) {
            c.text(30, y + 18, "Téléphone connecté : remplissez la page.", b20, B);
        } else if (st.phase == SetupState::Failed) {
            int top = y + 6;
            c.roundRect(14, top, 452, kBottom - 10 - top, 8, 2, B);
            para(st.error + " Corrigez sur la page et réessayez.", top + 30, r18, 4);
        }
        draw::footer(c, "", "BOOT : annuler");
    }

    void handle(Event e, Shell& s) override {
        if (e.press != Press::Short) return;
        if (e.key == Key::Back) {
            s.services().stopSetup();
            s.pop();
        } else if (e.key == Key::Ok && state_.phase == SetupState::Done) {
            s.services().stopSetup();
            if (s.services().paired()) s.pop();
            else s.replace(std::make_unique<PairingView>());
        }
    }

    void tick(uint32_t nowMs, Shell& s) override {
        if (!started_) {
            started_ = true;
            s.services().startSetup();
        }
        if (nowMs - lastPoll_ < 500) return;
        lastPoll_ = nowMs;
        SetupState now = s.services().setupState();
        if (now != state_) {
            bool big = now.phase != state_.phase;
            state_ = now;
            if (big) s.markFull();
            else s.markPartial();
        }
    }

    bool keepAwake() const override { return true; }
    bool dictation() const override { return true; }  // no dictation here

private:
    bool started_ = false;
    SetupState state_;
    uint32_t lastPoll_ = 0;
};

class SettingsView : public View {
public:
    void render(Canvas& c, Shell& s) override {
        draw::statusBar(c, "Réglages", s.status());
        auto& sv = s.services();
        std::string space = "Tous les espaces";
        for (auto& sp : s.data().spaces)
            if (sp.id == sv.space()) space = sp.name;
        std::string wifi = sv.wifiName();
        entries_ = {
            {"Associer à Farouk", sv.paired() ? "Associé · ● pour associer à nouveau" : "Non associé"},
            {"Wi-Fi et serveur", wifi.empty() ? "Non configuré · ● pour régler" : wifi + " · ● pour changer"},
            {"Espace affiché", space},
            {"Sens de l'écran", sv.flipped() ? "Retourné · ● pour changer" : "Normal · ● pour changer"},
            {"Mise à jour", "Version " + sv.version() + " · ● pour rechercher"},
            {"À propos", "Farouk " + sv.version()},
        };
        drawEntries(c, entries_, selected_, 58, 92);
        draw::footer(c, "▲▼ Choisir · ● Ouvrir ou changer", "BOOT : retour");
    }

    void handle(Event e, Shell& s) override {
        int n = static_cast<int>(entries_.empty() ? 6 : entries_.size());
        bool move = e.press == Press::Short || e.press == Press::Repeat;
        if (e.key == Key::Up && move) {
            selected_ = (selected_ + n - 1) % n;
            s.markPartial();
        } else if (e.key == Key::Down && move) {
            selected_ = (selected_ + 1) % n;
            s.markPartial();
        } else if (e.key == Key::Back && e.press == Press::Short) {
            s.pop();
        } else if (e.key == Key::Ok && e.press == Press::Short) {
            auto& sv = s.services();
            switch (selected_) {
                case 0: s.push(std::make_unique<PairingView>()); break;
                case 1: s.push(std::make_unique<SetupView>()); break;
                case 2: {
                    const auto& spaces = s.data().spaces;
                    size_t idx = 0;
                    for (size_t i = 0; i < spaces.size(); i++)
                        if (spaces[i].id == sv.space()) idx = i + 1;
                    idx = (idx + 1) % (spaces.size() + 1);
                    sv.setSpace(idx == 0 ? "" : spaces[idx - 1].id);
                    s.markPartial();
                    break;
                }
                case 3:
                    sv.setFlipped(!sv.flipped());
                    s.markFull();
                    break;
                case 4: s.push(std::make_unique<UpdateView>()); break;
                default:
                    s.push(std::make_unique<MessageView>("À propos", "Farouk " + sv.version() +
                                                                       " — tâches sur écran e-ink. Code source : "
                                                                       "github.com/vincpad/farouk"));
            }
        }
    }

private:
    std::vector<Entry> entries_;
    int selected_ = 0;
};

// --- Sounds -------------------------------------------------------------------

// The microSD as a USB drive (from Sons): the platform releases the card and
// exposes it to the computer; leaving restarts the device (the USB serial
// console comes back with it).
class UsbDiskView : public View {
public:
    void render(Canvas& c, Shell& s) override {
        draw::statusBar(c, "Carte SD", s.status());
        state_ = started_ ? s.services().usbDiskState() : UsbDisk::Off;
        std::string title, body, line1 = "● Quitter (l'écran redémarre)", line2;
        switch (state_) {
            case UsbDisk::Off:
                title = "Connexion…";
                break;
            case UsbDisk::NoCard:
                title = "Pas de carte SD";
                body = "Insérez une carte microSD formatée en FAT32, puis redémarrez l'écran.";
                line1 = "● ou BOOT : retour";
                break;
            case UsbDisk::Waiting:
                title = "Branchez le câble USB";
                body = "La carte SD apparaîtra sur l'ordinateur comme une clé USB.";
                break;
            case UsbDisk::Connected:
                title = "Carte SD branchée";
                body = "Copiez les sons dans le dossier « sons » (WAV 16 bits). Éjectez le disque sur "
                       "l'ordinateur avant de quitter.";
                break;
        }
        icons::usb(c, 30, 100, B);
        c.text(90, 134, title, b24, B);
        int y = 190;
        for (auto& l : Canvas::wrap(body, r22, 420, 8)) {
            c.text(30, y, l, r22, B);
            y += 34;
        }
        if (state_ != UsbDisk::NoCard)
            line2 = "Pendant ce mode, la console série USB est coupée.";
        draw::footer(c, line1, line2);
    }

    void handle(Event e, Shell& s) override {
        if (!started_) return;
        bool leave = (e.key == Key::Ok || e.key == Key::Back) && e.press == Press::Short;
        if (!leave) return;
        if (state_ == UsbDisk::NoCard) s.pop();
        else if (e.key == Key::Ok) s.services().restart();
    }

    void tick(uint32_t nowMs, Shell& s) override {
        if (!started_) {
            started_ = true;  // after the first frame (« Connexion… ») is shown
            s.services().startUsbDisk();
            s.markPartial();
            return;
        }
        if (nowMs - lastPoll_ < 500) return;
        lastPoll_ = nowMs;
        if (s.services().usbDiskState() != state_) s.markPartial();
    }

    bool keepAwake() const override { return state_ != UsbDisk::NoCard; }
    bool dictation() const override { return true; }  // no dictation here

private:
    UsbDisk state_ = UsbDisk::Off;
    bool started_ = false;
    uint32_t lastPoll_ = 0;
};

class SoundsView : public View {
public:
    void render(Canvas& c, Shell& s) override {
        draw::statusBar(c, "Sons", s.status());
        auto& sv = s.services();
        int playing = sv.playingSound();
        auto list = sv.soundList();
        count_ = static_cast<int>(list.size());
        int total = count_ + 1;  // the sounds, then « Carte SD sur l'ordinateur »
        // While a sound plays, the highlight follows it (▲▼ set the volume).
        int sel = playing >= 0 ? playing : std::min(selected_, total - 1);
        constexpr int kRows = 4;
        if (sel < first_) first_ = sel;
        if (sel >= first_ + kRows) first_ = sel - kRows + 1;
        std::vector<Entry> entries;
        for (int i = first_; i < total && i < first_ + kRows; i++) {
            if (i == count_) entries.push_back({"Carte SD sur l'ordinateur", "Copier des sons par le câble USB", icons::usb});
            else entries.push_back({list[i].name, i == playing ? "▶ En cours" : list[i].detail, icons::wave});
        }
        drawEntries(c, entries, sel - first_, 58, 86);
        if (total > first_ + kRows) c.textRight(462, 398, "▼ " + std::to_string(total - first_ - kRows) + " de plus", r16, B);
        c.hline(18, 404, 444, 2, B);

        int vol = sv.volume();
        c.text(18, 450, "Volume", b24, B);
        c.textRight(462, 450, std::to_string(vol) + " %", r24, B);
        c.roundRect(18, 468, 444, 30, 15, 3, B);
        if (vol > 0) c.fillRoundRect(23, 473, std::max(20, 434 * vol / 100), 20, 10, B);
        int left = s.soundMinutesLeft();
        c.text(18, 548, left > 0 ? "Minuterie : arrêt dans " + std::to_string(left) + " min" : "Minuterie : aucune",
               r22, B);
        c.text(18, 600,
               playing >= 0 && playing < count_ ? Canvas::ellipsize("▶ " + list[playing].name, b22, 444) : "Rien en cours",
               playing >= 0 ? b22 : r22, B);
        if (playing >= 0) {
            draw::footer(c, "▲▼ Volume · ● Arrêter · ● long : minuterie", "BOOT : retour (le son continue)");
        } else {
            draw::footer(c, "▲▼ Choisir · ● Écouter · ● long : minuterie", "BOOT : retour");
        }
    }

    void handle(Event e, Shell& s) override {
        auto& sv = s.services();
        bool move = e.press == Press::Short || e.press == Press::Repeat;
        int playing = sv.playingSound();
        if (e.key == Key::Back && e.press == Press::Short) {
            s.pop();
        } else if (e.key == Key::Ok && e.press == Press::Long) {
            timerMenu(s);
        } else if (playing >= 0) {
            if ((e.key == Key::Up || e.key == Key::Down) && move) {
                int v = std::clamp(sv.volume() + (e.key == Key::Up ? 5 : -5), 0, 100);
                sv.setVolume(v);
                s.markPartial();
            } else if (e.key == Key::Ok && e.press == Press::Short) {
                selected_ = playing;
                sv.stopSound();
                s.setSoundTimer(0);
                s.markPartial();
            }
        } else if (e.key == Key::Up && move) {
            selected_ = (selected_ + count_) % (count_ + 1);
            s.markPartial();
        } else if (e.key == Key::Down && move) {
            selected_ = (selected_ + 1) % (count_ + 1);
            s.markPartial();
        } else if (e.key == Key::Ok && e.press == Press::Short && selected_ == count_) {
            s.push(std::make_unique<UsbDiskView>());
        } else if (e.key == Key::Ok && e.press == Press::Short) {
            if (!sv.playSound(selected_)) {
                s.push(std::make_unique<MessageView>("Sons", "Le haut-parleur n'a pas pu démarrer."));
            }
            s.markPartial();
        }
    }

    void tick(uint32_t nowMs, Shell& s) override {
        // The minutes left, once a minute.
        if (s.soundMinutesLeft() > 0 && nowMs - lastDraw_ >= 60000) {
            lastDraw_ = nowMs;
            s.markPartial();
        }
    }

private:
    static void timerMenu(Shell& s) {
        std::vector<Choice> choices;
        for (int m : {0, 15, 30, 60}) {
            std::string label = m == 0 ? "Sans minuterie" : m == 60 ? "1 h" : std::to_string(m) + " min";
            choices.push_back({label, [m](Shell& sh) { sh.setSoundTimer(m); }});
        }
        s.push(std::make_unique<MenuView>("Minuterie", "Arrête le son au bout de…", std::move(choices), "Sons"));
    }

    int selected_ = 0, first_ = 0, count_ = sounds::kCount;
    uint32_t lastDraw_ = 0;
};

// --- Launcher ---------------------------------------------------------------

class LauncherView : public View {
public:
    void render(Canvas& c, Shell& s) override {
        draw::statusBar(c, "Farouk", s.status());
        const TodayData& d = s.data();
        std::string tasksSub;
        if (!s.services().paired()) tasksSub = "Non associé";
        else if (d.valid) {
            tasksSub = std::to_string(d.todayCount()) + " aujourd'hui";
            if (!d.overdue.empty()) tasksSub += ", dont " + std::to_string(d.overdue.size()) + " en retard";
        }
        std::vector<Entry> entries = {
            {"Tâches", tasksSub, icons::tasks},
            {"Liseuse", "Bientôt", icons::book, false},
            {"Sons", soundLine(s.services(), "Sons de la carte SD et bruits générés"), icons::wave},
            {"Réglages", "", icons::gear},
        };
        drawEntries(c, entries, selected_, 58, 86);
        c.hline(18, 404, 444, 2, B);
        if (selected_ == 0 || selected_ == 3) preview(c, s);
        else {
            int y = 450;
            for (auto& l : Canvas::wrap(selected_ == 1 ? "Liseuse : vos livres EPUB et TXT depuis la carte microSD. Bientôt."
                                                       : "Sons : un aspirateur et des bruits blanc, rose et brun, en "
                                                         "continu, avec volume et minuterie. Le son continue quand "
                                                         "vous quittez l'app.",
                                        r22, 440, 4)) {
                c.text(18, y, l, r22, B);
                y += 34;
            }
        }
        draw::footer(c, "▲▼ Choisir · ● Ouvrir", "BOOT maintenu : dicter · PWR : veille");
    }

    void handle(Event e, Shell& s) override {
        bool move = e.press == Press::Short || e.press == Press::Repeat;
        if (e.key == Key::Up && move) {
            selected_ = (selected_ + 3) % 4;
            s.markPartial();
        } else if (e.key == Key::Down && move) {
            selected_ = (selected_ + 1) % 4;
            s.markPartial();
        } else if (e.key == Key::Ok && e.press == Press::Short) {
            if (selected_ == 0) s.push(std::make_unique<TasksView>());
            else if (selected_ == 2) s.push(std::make_unique<SoundsView>());
            else if (selected_ == 3) s.push(std::make_unique<SettingsView>());
        }
    }

private:
    void preview(Canvas& c, Shell& s) {
        const TodayData& d = s.data();
        c.text(18, 442, "Aujourd'hui", b24, B);
        if (d.valid) c.text(18, 466, dates::longDate(d.date), r16, B);
        std::vector<const Task*> list;
        for (auto* v : {&d.overdue, &d.today})
            for (auto& t : *v)
                if (!s.hidden(t.id)) list.push_back(&t);
        int y = 478;
        for (size_t i = 0; i < list.size() && i < 4; i++, y += 40) {
            draw::checkbox(c, 18, y, 24, B);
            c.text(56, y + 20, Canvas::ellipsize(list[i]->title, r22, 400), r22, B);
        }
        if (list.size() > 4) c.text(56, 660, "+ " + std::to_string(list.size() - 4) + " autres", r16, B);
        c.dashedRect(18, 676, 444, 44, 2, 6, 5, B);
        int w1 = Canvas::textWidth("Maintenir BOOT", b15), w2 = Canvas::textWidth(" pour dicter une tâche", r16);
        int x = 240 - (w1 + w2) / 2;
        c.text(x, 704, "Maintenir BOOT", b15, B);
        c.text(x + w1, 704, " pour dicter une tâche", r16, B);
    }

    int selected_ = 0;
};

}  // namespace

std::unique_ptr<View> makeLauncher() { return std::make_unique<LauncherView>(); }

// --- Shell ------------------------------------------------------------------

Shell::Shell(Services& services, TodayData& data, Status& status)
    : services_(services), data_(data), status_(status) {
    stack_.push_back(makeLauncher());
}

void Shell::markPartial() {
    if (refresh_ == Refresh::None) refresh_ = Refresh::Partial;
}

void Shell::push(std::unique_ptr<View> v) {
    stack_.push_back(std::move(v));
    markFull();
}

void Shell::openSetup() { push(std::make_unique<SetupView>()); }

void Shell::pop() {
    if (stack_.size() > 1) stack_.pop_back();
    markFull();
}

void Shell::replace(std::unique_ptr<View> v) {
    stack_.back() = std::move(v);
    markFull();
}

void Shell::home() {
    commitPending();
    while (stack_.size() > 1) stack_.pop_back();
    markFull();
}

void Shell::deferred(std::string label, std::function<void()> commit, std::string hiddenTaskId) {
    if (!commit) {  // cancel
        pending_ = nullptr;
        banner_.clear();
        hiddenId_.clear();
        return;
    }
    commitPending();
    banner_ = std::move(label);
    pending_ = std::move(commit);
    hiddenId_ = std::move(hiddenTaskId);
    pendingAt_ = now_;
}

void Shell::commitPending() {
    if (!pending_) return;
    auto run = std::move(pending_);
    pending_ = nullptr;
    banner_.clear();
    run();
    hiddenId_.clear();
    markPartial();
}

void Shell::setSoundTimer(int minutes) {
    soundStopAt_ = minutes > 0 ? now_ + static_cast<uint32_t>(minutes) * 60000 : 0;
    if (soundStopAt_ == 0) soundStopAt_ = minutes > 0 ? 1 : 0;
    markPartial();
}

int Shell::soundMinutesLeft() const {
    if (soundStopAt_ == 0 || soundStopAt_ <= now_) return 0;
    return static_cast<int>((soundStopAt_ - now_ + 59999) / 60000);
}

bool Shell::hidden(const std::string& id) const { return !hiddenId_.empty() && id == hiddenId_; }

void Shell::removeTask(const std::string& id) {
    for (auto* v : {&data_.overdue, &data_.today, &data_.upcoming})
        v->erase(std::remove_if(v->begin(), v->end(), [&](const Task& t) { return t.id == id; }), v->end());
    markPartial();
}

void Shell::handle(Event e, uint32_t nowMs) {
    now_ = nowMs;
    // Global: BOOT held starts a dictation from any screen but the dictation ones.
    if (e.key == Key::Back && e.press == Press::HoldStart) {
        if (!stack_.back()->dictation() && services_.paired()) {
            commitPending();
            if (stack_.back()->dismissOnDictation()) stack_.pop_back();
            if (services_.startRecording()) push(std::make_unique<ListeningView>());
            else push(std::make_unique<MessageView>("Dictée", "Le micro n'a pas pu démarrer."));
        }
        return;
    }
    stack_.back()->handle(e, *this);
}

void Shell::tick(uint32_t nowMs) {
    now_ = nowMs;
    auto work = std::move(work_);
    work_.clear();
    for (auto& w : work) w();
    if (pending_ && nowMs - pendingAt_ >= kUndoMs) commitPending();
    if (soundStopAt_ != 0 && nowMs >= soundStopAt_) {
        soundStopAt_ = 0;
        services_.stopSound();
        markPartial();
    }
    stack_.back()->tick(nowMs, *this);
}

void Shell::render(Canvas& c) {
    c.clear(Wh);
    stack_.back()->render(c, *this);
}

Refresh Shell::takeRefresh() {
    Refresh r = refresh_;
    refresh_ = Refresh::None;
    return r;
}

bool Shell::keepAwake() const {
    // A playing sound keeps the device awake (light sleep would stop it).
    return pending_ != nullptr || !work_.empty() || stack_.back()->keepAwake() || services_.playingSound() >= 0;
}

void Shell::renderAmbient(Canvas& c) {
    c.clear(Wh);
    const TodayData& d = data_;
    if (!d.valid) {
        c.text(30, 140, "Farouk", b58, B);
        int y = 220;
        for (auto& l : Canvas::wrap(services_.paired() ? "Pas encore de données : l'écran se met à jour dès qu'il "
                                                         "est connecté."
                                                       : "Associez l'écran : Réglages → Associer à Farouk.",
                                    r22, 420, 5)) {
            c.text(30, y, l, r22, B);
            y += 34;
        }
    } else {
        c.text(30, 78, dates::weekdayName(d.date), r24, B);
        c.text(30, 140, dates::dayMonth(d.date), b58, B);
        int top = 180;  // the task summary's baseline
        const Weather& w = status_.weather;
        if (w.valid) {
            wmo::icon(c, w.code, 30, 162, 96);
            c.text(146, 214, std::to_string(w.temperature) + "°", b58, B);
            c.text(146, 246, Canvas::ellipsize(wmo::label(w.code), r22, 304), r22, B);
            std::string where = w.place;
            if (!w.updatedAt.empty()) where += (where.empty() ? "" : " · ") + std::string("relevé à ") + w.updatedAt;
            c.text(146, 272, Canvas::ellipsize(where, r16, 304), r16, B);
            // The next days in columns: day, icon, max / min, rain chance.
            int cols = std::max<int>(1, static_cast<int>(w.days.size()));
            int cw = 420 / std::max(cols, kForecastDays);
            for (int i = 0; i < static_cast<int>(w.days.size()); i++) {
                const DayForecast& f = w.days[i];
                int cx = 30 + i * cw + cw / 2;
                std::string name = i == 0 ? "Auj." : dates::weekdayName(f.date).substr(0, 3) + ".";
                auto center = [&](int y, const std::string& s, const Font& font) {
                    c.text(cx - Canvas::textWidth(s, font) / 2, y, s, font, B);
                };
                center(308, name, b15);
                wmo::icon(c, f.code, cx - 22, 318, 44);
                center(386, std::to_string(f.max) + "° " + std::to_string(f.min) + "°", r16);
                if (f.rain >= 10) center(408, std::to_string(f.rain) + " %", r16);
            }
            top = 442;
        }
        int n = d.todayCount();
        std::string summary = n == 0 ? "Rien pour aujourd'hui" : plural(n, "tâche aujourd'hui", "tâches aujourd'hui");
        if (!d.overdue.empty()) summary += ", dont " + std::to_string(d.overdue.size()) + " en retard";
        c.text(30, top, summary, r22, B);
        c.hline(30, top + 20, 420, 3, B);
        std::vector<const Task*> list;
        for (auto* v : {&d.overdue, &d.today})
            for (auto& t : *v) list.push_back(&t);
        int y = top + 46;
        int step = w.valid ? 48 : 56;
        size_t shown = 0;
        for (; shown < list.size() && y + 30 < 680; shown++, y += step) {
            const Task& t = *list[shown];
            std::string right = t.dueDate < d.date ? "! " + (t.dueDate == dates::addDays(d.date, -1)
                                                                 ? std::string("hier")
                                                                 : dates::shortDayMonth(t.dueDate))
                                                   : t.dueTime;
            int rw = right.empty() ? 0 : Canvas::textWidth(right, r18) + 12;
            draw::checkbox(c, 30, y, 26, B);
            c.text(72, y + 22, Canvas::ellipsize(t.title, r24, 378 - rw), r24, B);
            if (!right.empty()) c.textRight(450, y + 22, right, r18, B);
        }
        if (shown < list.size()) {
            int more = static_cast<int>(list.size() - shown);
            c.text(72, 690, "+ " + plural(more, "autre", "autres"), r16, B);
        }
    }
    c.hline(30, 700, 420, 2, B);
    std::string line = status_.syncedAt.empty() ? "Pas encore synchronisé" : "Synchronisé à " + status_.syncedAt;
    if (status_.battery >= 0) line += " · batterie " + std::to_string(status_.battery) + " %";
    c.text(30, 736, line, r16, B);
    c.text(30, 764,
           Canvas::ellipsize(services_.playingSound() >= 0 ? soundLine(services_, "") + " · un bouton pour réveiller"
                                                           : "Un bouton pour réveiller · BOOT maintenu pour dicter",
                             r16, 420),
           r16, B);
}

}  // namespace farouk
