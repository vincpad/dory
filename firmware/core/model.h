// What the device shows and sends, decoded from the /api/display/* JSON
// (docs/decisions/0011-appareil-eink.md).
#pragma once
#include <string>
#include <string_view>
#include <vector>

namespace farouk {

struct Task {
    std::string id, title, dueDate, dueTime, project, parent;
    int priority = 4;
    bool recurring = false;
};

struct NamedRef {
    std::string id, name;
};

struct TodayData {
    std::string date, timezone;
    std::vector<NamedRef> spaces, projects;
    std::vector<Task> overdue, today, upcoming;
    bool valid = false;

    int todayCount() const { return static_cast<int>(overdue.size() + today.size()); }
    std::string projectName(const std::string& id) const;
};

// A task understood from a dictation, kept as the server's JSON to send back.
struct Draft {
    std::string title, dueDate, dueTime, projectId, json;
    int priority = 4;
};

struct VoiceResult {
    std::string status;  // "ok", "to_parse" or "" (transport error)
    std::string transcript, error;
    std::vector<Draft> drafts;
};

bool parseToday(std::string_view json, TodayData& out);
bool parseVoice(std::string_view json, VoiceResult& out);
// Body of POST /api/display/tasks.
std::string createBody(const std::vector<Draft>& drafts, std::string_view timezone, std::string_view transcript);

}  // namespace farouk
