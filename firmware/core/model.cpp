#include "model.h"

#include <memory>

#include "cJSON.h"

namespace farouk {
namespace {

using Json = std::unique_ptr<cJSON, decltype(&cJSON_Delete)>;

std::string str(const cJSON* o, const char* key) {
    const cJSON* v = cJSON_GetObjectItemCaseSensitive(o, key);
    return cJSON_IsString(v) && v->valuestring ? v->valuestring : "";
}

int num(const cJSON* o, const char* key, int fallback) {
    const cJSON* v = cJSON_GetObjectItemCaseSensitive(o, key);
    return cJSON_IsNumber(v) ? v->valueint : fallback;
}

std::vector<Task> tasks(const cJSON* root, const char* key) {
    std::vector<Task> out;
    const cJSON* arr = cJSON_GetObjectItemCaseSensitive(root, key);
    const cJSON* t;
    cJSON_ArrayForEach(t, arr) {
        Task task;
        task.id = str(t, "id");
        task.title = str(t, "title");
        task.dueDate = str(t, "due_date");
        task.dueTime = str(t, "due_time");
        task.project = str(t, "project");
        task.parent = str(t, "parent");
        task.priority = num(t, "priority", 4);
        task.recurring = cJSON_IsTrue(cJSON_GetObjectItemCaseSensitive(t, "recurring"));
        if (!task.id.empty()) out.push_back(std::move(task));
    }
    return out;
}

std::vector<NamedRef> refs(const cJSON* root, const char* key) {
    std::vector<NamedRef> out;
    const cJSON* item;
    cJSON_ArrayForEach(item, cJSON_GetObjectItemCaseSensitive(root, key)) {
        out.push_back({str(item, "id"), str(item, "name")});
    }
    return out;
}

}  // namespace

std::string TodayData::projectName(const std::string& id) const {
    for (const auto& p : projects)
        if (p.id == id) return p.name;
    return "";
}

bool parseToday(std::string_view json, TodayData& out) {
    Json root(cJSON_ParseWithLength(json.data(), json.size()), cJSON_Delete);
    if (!root || !cJSON_IsObject(root.get())) return false;
    TodayData d;
    d.date = str(root.get(), "date");
    d.timezone = str(root.get(), "timezone");
    d.spaces = refs(root.get(), "spaces");
    d.projects = refs(root.get(), "projects");
    d.overdue = tasks(root.get(), "overdue");
    d.today = tasks(root.get(), "today");
    d.upcoming = tasks(root.get(), "upcoming");
    d.valid = !d.date.empty();
    if (!d.valid) return false;
    out = std::move(d);
    return true;
}

bool parseVoice(std::string_view json, VoiceResult& out) {
    Json root(cJSON_ParseWithLength(json.data(), json.size()), cJSON_Delete);
    if (!root || !cJSON_IsObject(root.get())) return false;
    VoiceResult r;
    r.status = str(root.get(), "status");
    r.transcript = str(root.get(), "transcript");
    r.error = str(root.get(), "error");
    const cJSON* item;
    cJSON_ArrayForEach(item, cJSON_GetObjectItemCaseSensitive(root.get(), "items")) {
        const cJSON* draft = cJSON_GetObjectItemCaseSensitive(item, "draft");
        if (!cJSON_IsObject(draft)) continue;
        Draft d;
        d.title = str(draft, "title");
        d.dueDate = str(draft, "due_date");
        d.dueTime = str(draft, "due_time");
        d.projectId = str(draft, "project_id");
        d.priority = num(draft, "priority", 4);
        char* raw = cJSON_PrintUnformatted(draft);
        if (raw) {
            d.json = raw;
            cJSON_free(raw);
        }
        if (!d.title.empty()) r.drafts.push_back(std::move(d));
    }
    out = std::move(r);
    return !out.status.empty();
}

std::string createBody(const std::vector<Draft>& drafts, std::string_view timezone, std::string_view transcript) {
    Json root(cJSON_CreateObject(), cJSON_Delete);
    cJSON* arr = cJSON_AddArrayToObject(root.get(), "tasks");
    for (const auto& d : drafts) {
        cJSON* parsed = cJSON_ParseWithLength(d.json.data(), d.json.size());
        if (parsed) cJSON_AddItemToArray(arr, parsed);
    }
    cJSON_AddStringToObject(root.get(), "timezone", std::string(timezone).c_str());
    cJSON_AddStringToObject(root.get(), "transcript", std::string(transcript).c_str());
    char* raw = cJSON_PrintUnformatted(root.get());
    std::string out = raw ? raw : "{}";
    cJSON_free(raw);
    return out;
}

}  // namespace farouk
