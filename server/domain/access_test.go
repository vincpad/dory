package domain_test

import (
	"net/http"
	"strings"
	"testing"

	"github.com/pocketbase/pocketbase/tests"

	"github.com/todo-kickoff/server/domain"
)

const api = "/api/collections/"

// sc builds an API scenario on a fresh copy of the fixture.
func sc(name, method, url, token, body string, status int, expected ...string) tests.ApiScenario {
	s := tests.ApiScenario{
		Name:           name,
		Method:         method,
		URL:            url,
		ExpectedStatus: status,
		TestAppFactory: newApp,
	}
	if token != "" {
		s.Headers = map[string]string{"Authorization": token}
	}
	if body != "" {
		s.Body = strings.NewReader(body)
		if s.Headers == nil {
			s.Headers = map[string]string{}
		}
		s.Headers["Content-Type"] = "application/json"
	}
	for _, e := range expected {
		if strings.HasPrefix(e, "!") {
			s.NotExpectedContent = append(s.NotExpectedContent, e[1:])
		} else {
			s.ExpectedContent = append(s.ExpectedContent, e)
		}
	}
	if len(s.ExpectedContent) == 0 && status < 300 && status != http.StatusNoContent {
		s.ExpectedContent = []string{"{"}
	}
	if status >= 400 && len(s.ExpectedContent) == 0 {
		s.ExpectedContent = []string{`"status":`}
	}
	return s
}

func runAll(t *testing.T, scenarios []tests.ApiScenario) {
	t.Helper()
	for _, s := range scenarios {
		s.Test(t)
	}
}

func TestUsersAccess(t *testing.T) {
	runAll(t, []tests.ApiScenario{
		sc("anonymous signup is closed", http.MethodPost, api+"users/records", "",
			`{"email":"eve@example.com","password":"password123","passwordConfirm":"password123"}`, http.StatusForbidden),
		sc("anonymous sees no user", http.MethodGet, api+"users/records", "", "", http.StatusOK, `"totalItems":0`),
		sc("co-member sees the other user without email", http.MethodGet, api+"users/records/"+aliceID, fx.bobToken, "",
			http.StatusOK, `"id":"`+aliceID+`"`, "!alice@example.com"),
		sc("non co-member is hidden", http.MethodGet, api+"users/records/"+carolID, fx.bobToken, "", http.StatusNotFound),
		sc("carol only sees herself", http.MethodGet, api+"users/records", fx.carolToken, "", http.StatusOK, `"totalItems":1`),
		sc("cannot update another user", http.MethodPatch, api+"users/records/"+aliceID, fx.bobToken, `{"name":"x"}`, http.StatusNotFound),
	})
}

func TestSpacesAccess(t *testing.T) {
	alicePro := fx.aliceSpaces[domain.SpaceProName]
	runAll(t, []tests.ApiScenario{
		sc("owner lists own spaces only", http.MethodGet, api+"spaces/records", fx.aliceToken, "", http.StatusOK,
			`"totalItems":2`, alicePro, "!"+fx.bobSpaces[domain.SpaceProName]),
		sc("other user cannot view", http.MethodGet, api+"spaces/records/"+alicePro, fx.bobToken, "", http.StatusNotFound),
		sc("other user cannot update", http.MethodPatch, api+"spaces/records/"+alicePro, fx.bobToken, `{"name":"x"}`, http.StatusNotFound),
		sc("other user cannot delete", http.MethodDelete, api+"spaces/records/"+alicePro, fx.bobToken, "", http.StatusNotFound),
		sc("owner creates a space", http.MethodPost, api+"spaces/records", fx.aliceToken,
			`{"user_id":"`+aliceID+`","name":"Asso"}`, http.StatusOK, `"name":"Asso"`),
		sc("cannot create a space for someone else", http.MethodPost, api+"spaces/records", fx.bobToken,
			`{"user_id":"`+aliceID+`","name":"Asso"}`, http.StatusBadRequest),
		sc("cannot give away a space", http.MethodPatch, api+"spaces/records/"+alicePro, fx.aliceToken,
			`{"user_id":"`+bobID+`"}`, http.StatusNotFound),
		sc("client-generated UUID is accepted", http.MethodPost, api+"spaces/records", fx.aliceToken,
			`{"id":"11111111-2222-4333-8444-555555555555","user_id":"`+aliceID+`","name":"Famille"}`,
			http.StatusOK, `"id":"11111111-2222-4333-8444-555555555555"`),
		sc("non-UUID id is rejected", http.MethodPost, api+"spaces/records", fx.aliceToken,
			`{"id":"abc","user_id":"`+aliceID+`","name":"Famille"}`, http.StatusBadRequest),
	})
}

func TestProjectsAccess(t *testing.T) {
	aliceInbox := fx.aliceInboxes[domain.SpacePersoName]
	runAll(t, []tests.ApiScenario{
		sc("member sees shared project", http.MethodGet, api+"projects/records/"+sharedProjectID, fx.bobToken, "", http.StatusOK),
		sc("non-member cannot see private inbox", http.MethodGet, api+"projects/records/"+aliceInbox, fx.bobToken, "", http.StatusNotFound),
		sc("non-member cannot see shared project", http.MethodGet, api+"projects/records/"+sharedProjectID, fx.carolToken, "", http.StatusNotFound),
		sc("bob lists his 2 inboxes + shared", http.MethodGet, api+"projects/records", fx.bobToken, "", http.StatusOK,
			`"totalItems":3`, "!"+aliceInbox),
		sc("member cannot delete shared project", http.MethodDelete, api+"projects/records/"+sharedProjectID, fx.bobToken, "", http.StatusNotFound),
		sc("member cannot take ownership", http.MethodPatch, api+"projects/records/"+sharedProjectID, fx.bobToken,
			`{"owner_id":"`+bobID+`"}`, http.StatusNotFound),
		sc("member can rename shared project", http.MethodPatch, api+"projects/records/"+sharedProjectID, fx.bobToken,
			`{"name":"Appart"}`, http.StatusOK, `"name":"Appart"`),
		sc("cannot create a project owned by someone else", http.MethodPost, api+"projects/records", fx.bobToken,
			`{"owner_id":"`+aliceID+`","name":"x"}`, http.StatusBadRequest),
		sc("cannot create an inbox", http.MethodPost, api+"projects/records", fx.aliceToken,
			`{"owner_id":"`+aliceID+`","name":"x","is_inbox":true}`, http.StatusBadRequest),
		sc("cannot delete an inbox", http.MethodDelete, api+"projects/records/"+aliceInbox, fx.aliceToken, "", http.StatusNotFound),
		sc("owner deletes shared project", http.MethodDelete, api+"projects/records/"+sharedProjectID, fx.aliceToken, "", http.StatusNoContent),
	})
}

func TestProjectMembersAccess(t *testing.T) {
	aliceInbox := fx.aliceInboxes[domain.SpacePersoName]
	runAll(t, []tests.ApiScenario{
		sc("member sees the members of a shared project", http.MethodGet,
			api+"project_members/records?filter=(project_id='"+sharedProjectID+"')", fx.bobToken, "", http.StatusOK, `"totalItems":2`),
		sc("outsider sees no member row", http.MethodGet,
			api+"project_members/records?filter=(project_id='"+sharedProjectID+"')", fx.carolToken, "", http.StatusOK, `"totalItems":0`),
		sc("cannot join someone else's project", http.MethodPost, api+"project_members/records", fx.carolToken,
			`{"project_id":"`+sharedProjectID+`","user_id":"`+carolID+`","role":"member"}`, http.StatusBadRequest),
		sc("owner shares with carol, filed in her default space", http.MethodPost, api+"project_members/records", fx.aliceToken,
			`{"project_id":"`+sharedProjectID+`","user_id":"`+carolID+`","role":"member"}`, http.StatusOK, `"space_id":"`),
		sc("owner cannot file a member in a foreign space", http.MethodPost, api+"project_members/records", fx.aliceToken,
			`{"project_id":"`+sharedProjectID+`","user_id":"`+carolID+`","role":"member","space_id":"`+fx.aliceSpaces[domain.SpaceProName]+`"}`,
			http.StatusBadRequest, "foreign_space"),
		sc("inbox cannot be shared", http.MethodPost, api+"project_members/records", fx.aliceToken,
			`{"project_id":"`+aliceInbox+`","user_id":"`+bobID+`","role":"member"}`, http.StatusBadRequest),
		sc("cannot add a second owner", http.MethodPost, api+"project_members/records", fx.aliceToken,
			`{"project_id":"`+sharedProjectID+`","user_id":"`+carolID+`","role":"owner"}`, http.StatusBadRequest),
		sc("duplicate membership is rejected", http.MethodPost, api+"project_members/records", fx.aliceToken,
			`{"project_id":"`+sharedProjectID+`","user_id":"`+bobID+`","role":"member"}`, http.StatusBadRequest),
		sc("member files the project in his Pro space", http.MethodPatch, api+"project_members/records/"+fx.bobSharedMemberID, fx.bobToken,
			`{"space_id":"`+fx.bobSpaces[domain.SpaceProName]+`"}`, http.StatusOK),
		sc("owner cannot edit bob's row", http.MethodPatch, api+"project_members/records/"+fx.bobSharedMemberID, fx.aliceToken,
			`{"position":"b0"}`, http.StatusNotFound),
		sc("member cannot promote himself", http.MethodPatch, api+"project_members/records/"+fx.bobSharedMemberID, fx.bobToken,
			`{"role":"owner"}`, http.StatusNotFound),
		sc("outsider cannot remove a member", http.MethodDelete, api+"project_members/records/"+fx.bobSharedMemberID, fx.carolToken, "", http.StatusNotFound),
		sc("member leaves the project", http.MethodDelete, api+"project_members/records/"+fx.bobSharedMemberID, fx.bobToken, "", http.StatusNoContent),
	})
}

func TestTasksAccess(t *testing.T) {
	aliceInbox := fx.aliceInboxes[domain.SpacePersoName]
	runAll(t, []tests.ApiScenario{
		sc("member sees shared task", http.MethodGet, api+"tasks/records/"+sharedTaskID, fx.bobToken, "", http.StatusOK),
		sc("other user cannot see private task", http.MethodGet, api+"tasks/records/"+aliceTaskID, fx.bobToken, "", http.StatusNotFound),
		sc("outsider cannot see shared task", http.MethodGet, api+"tasks/records/"+sharedTaskID, fx.carolToken, "", http.StatusNotFound),
		sc("bob lists shared tasks only", http.MethodGet, api+"tasks/records", fx.bobToken, "", http.StatusOK,
			`"totalItems":2`, "!"+aliceTaskID),
		sc("member creates a task with defaults", http.MethodPost, api+"tasks/records", fx.bobToken,
			`{"project_id":"`+sharedProjectID+`","title":"Vaisselle"}`, http.StatusOK,
			`"priority":4`, `"status":"open"`, `"timezone":"Europe/Paris"`, `"recurrence_mode":"fixed"`),
		sc("cannot create a task in a foreign project", http.MethodPost, api+"tasks/records", fx.bobToken,
			`{"project_id":"`+aliceInbox+`","title":"x"}`, http.StatusBadRequest),
		sc("cannot move a task into a foreign project", http.MethodPatch, api+"tasks/records/"+sharedTaskID, fx.bobToken,
			`{"project_id":"`+aliceInbox+`"}`, http.StatusNotFound),
		sc("other user cannot update private task", http.MethodPatch, api+"tasks/records/"+aliceTaskID, fx.bobToken,
			`{"title":"x"}`, http.StatusNotFound),
		sc("other user cannot delete private task", http.MethodDelete, api+"tasks/records/"+aliceTaskID, fx.bobToken, "", http.StatusNotFound),
		sc("assign to a member", http.MethodPatch, api+"tasks/records/"+sharedTaskID, fx.aliceToken,
			`{"assignee_id":"`+bobID+`"}`, http.StatusOK, `"assignee_id":"`+bobID+`"`),
		sc("cannot assign to a non-member", http.MethodPatch, api+"tasks/records/"+sharedTaskID, fx.aliceToken,
			`{"assignee_id":"`+carolID+`"}`, http.StatusBadRequest, "not_member"),
		sc("subtask depth is limited to 2 levels", http.MethodPost, api+"tasks/records", fx.aliceToken,
			`{"project_id":"`+sharedProjectID+`","parent_id":"`+sharedSubtaskID+`","title":"x"}`, http.StatusBadRequest, "too_deep"),
		sc("a parent cannot become a subtask", http.MethodPatch, api+"tasks/records/"+sharedTaskID, fx.aliceToken,
			`{"parent_id":"`+aliceTaskID+`"}`, http.StatusBadRequest),
		sc("subtask must stay in its parent's project", http.MethodPost, api+"tasks/records", fx.aliceToken,
			`{"project_id":"`+aliceInbox+`","parent_id":"`+sharedTaskID+`","title":"x"}`, http.StatusBadRequest, "project_mismatch"),
		sc("invalid timezone", http.MethodPost, api+"tasks/records", fx.aliceToken,
			`{"project_id":"`+aliceInbox+`","title":"x","timezone":"Mars/Olympus"}`, http.StatusBadRequest, "invalid_timezone"),
		sc("time without date", http.MethodPost, api+"tasks/records", fx.aliceToken,
			`{"project_id":"`+aliceInbox+`","title":"x","due_time":"09:00"}`, http.StatusBadRequest, "time_without_date"),
		sc("impossible date", http.MethodPost, api+"tasks/records", fx.aliceToken,
			`{"project_id":"`+aliceInbox+`","title":"x","due_date":"2026-02-30"}`, http.StatusBadRequest, "invalid_date"),
		sc("invalid rrule", http.MethodPost, api+"tasks/records", fx.aliceToken,
			`{"project_id":"`+aliceInbox+`","title":"x","rrule":"FREQ=WEEKLY;FREQ=DAILY"}`, http.StatusBadRequest, "invalid_rrule"),
		sc("recurring task without date starts at its first occurrence", http.MethodPost, api+"tasks/records", fx.aliceToken,
			`{"project_id":"`+aliceInbox+`","title":"x","rrule":"freq=monthly;bymonthday=-1"}`, http.StatusOK,
			`"rrule":"FREQ=MONTHLY;BYMONTHDAY=-1"`, `"due_date":"2026-12-31"`),
		sc("priority out of range", http.MethodPost, api+"tasks/records", fx.aliceToken,
			`{"project_id":"`+aliceInbox+`","title":"x","priority":5}`, http.StatusBadRequest),
	})
}

func TestLabelsAccess(t *testing.T) {
	runAll(t, []tests.ApiScenario{
		sc("owner sees own label", http.MethodGet, api+"labels/records/"+aliceLabelID, fx.aliceToken, "", http.StatusOK),
		sc("other user cannot see label", http.MethodGet, api+"labels/records/"+aliceLabelID, fx.bobToken, "", http.StatusNotFound),
		sc("cannot create a label for someone else", http.MethodPost, api+"labels/records", fx.bobToken,
			`{"user_id":"`+aliceID+`","name":"x"}`, http.StatusBadRequest),
		sc("owner tags a shared task", http.MethodPost, api+"task_labels/records", fx.aliceToken,
			`{"task_id":"`+sharedTaskID+`","label_id":"`+aliceLabelID+`","user_id":"`+aliceID+`"}`, http.StatusOK),
		sc("cannot use someone else's label", http.MethodPost, api+"task_labels/records", fx.bobToken,
			`{"task_id":"`+sharedTaskID+`","label_id":"`+aliceLabelID+`","user_id":"`+bobID+`"}`, http.StatusBadRequest),
		sc("cannot tag an invisible task", http.MethodPost, api+"task_labels/records", fx.carolToken,
			`{"task_id":"`+sharedTaskID+`","label_id":"`+aliceLabelID+`","user_id":"`+carolID+`"}`, http.StatusBadRequest),
	})
}

func TestRemindersAccess(t *testing.T) {
	runAll(t, []tests.ApiScenario{
		sc("owner sees own reminder", http.MethodGet, api+"reminders/records/"+aliceReminderID, fx.aliceToken, "", http.StatusOK),
		sc("co-member cannot see someone else's reminder", http.MethodGet, api+"reminders/records/"+aliceReminderID, fx.bobToken, "", http.StatusNotFound),
		sc("member sets own reminder on shared task", http.MethodPost, api+"reminders/records", fx.bobToken,
			`{"task_id":"`+sharedTaskID+`","user_id":"`+bobID+`","type":"offset","offset_minutes":-60}`, http.StatusOK),
		sc("cannot set a reminder on an invisible task", http.MethodPost, api+"reminders/records", fx.bobToken,
			`{"task_id":"`+aliceTaskID+`","user_id":"`+bobID+`","type":"offset","offset_minutes":-60}`, http.StatusBadRequest),
		sc("absolute reminder requires remind_at", http.MethodPost, api+"reminders/records", fx.bobToken,
			`{"task_id":"`+sharedTaskID+`","user_id":"`+bobID+`","type":"absolute"}`, http.StatusBadRequest),
	})
}

func TestCompletionsAccess(t *testing.T) {
	runAll(t, []tests.ApiScenario{
		sc("member sees completions of shared task", http.MethodGet, api+"completions/records/"+completionID, fx.bobToken, "", http.StatusOK),
		sc("outsider cannot see completions", http.MethodGet, api+"completions/records/"+completionID, fx.carolToken, "", http.StatusNotFound),
		sc("member completes an occurrence, completed_at defaults to now", http.MethodPost, api+"completions/records", fx.bobToken,
			`{"task_id":"`+sharedTaskID+`","occurrence_date":"2026-12-19","completed_by":"`+bobID+`"}`, http.StatusOK,
			`"completed_at":"2026-12-19 09:00:00.000Z"`),
		sc("same occurrence twice is rejected", http.MethodPost, api+"completions/records", fx.bobToken,
			`{"task_id":"`+sharedTaskID+`","occurrence_date":"2026-12-18","completed_by":"`+bobID+`"}`, http.StatusBadRequest),
		sc("cannot complete on behalf of someone else", http.MethodPost, api+"completions/records", fx.bobToken,
			`{"task_id":"`+sharedTaskID+`","occurrence_date":"2026-12-20","completed_by":"`+aliceID+`"}`, http.StatusBadRequest),
		sc("cannot complete an invisible task", http.MethodPost, api+"completions/records", fx.bobToken,
			`{"task_id":"`+aliceTaskID+`","occurrence_date":"2026-12-19","completed_by":"`+bobID+`"}`, http.StatusBadRequest),
		sc("completions are immutable", http.MethodPatch, api+"completions/records/"+completionID, fx.aliceToken,
			`{"occurrence_date":"2026-12-17"}`, http.StatusForbidden),
	})
}

func TestDevicesAndSettingsAccess(t *testing.T) {
	runAll(t, []tests.ApiScenario{
		sc("owner sees own device", http.MethodGet, api+"devices/records/"+aliceDeviceID, fx.aliceToken, "", http.StatusOK),
		sc("other user cannot see device", http.MethodGet, api+"devices/records/"+aliceDeviceID, fx.bobToken, "", http.StatusNotFound),
		sc("cannot register a device for someone else", http.MethodPost, api+"devices/records", fx.bobToken,
			`{"user_id":"`+aliceID+`","platform":"web"}`, http.StatusBadRequest),
		sc("owner sees own settings", http.MethodGet, api+"settings/records/"+fx.aliceSettingsID, fx.aliceToken, "", http.StatusOK,
			`"default_space_id":"`+fx.aliceSpaces[domain.SpacePersoName]+`"`),
		sc("other user cannot see settings", http.MethodGet, api+"settings/records/"+fx.aliceSettingsID, fx.bobToken, "", http.StatusNotFound),
		sc("settings are not created by clients", http.MethodPost, api+"settings/records", fx.aliceToken,
			`{"user_id":"`+aliceID+`"}`, http.StatusForbidden),
		sc("default space must be one's own", http.MethodPatch, api+"settings/records/"+fx.aliceSettingsID, fx.aliceToken,
			`{"default_space_id":"`+fx.bobSpaces[domain.SpaceProName]+`"}`, http.StatusBadRequest, "foreign_space"),
		sc("owner changes default space", http.MethodPatch, api+"settings/records/"+fx.aliceSettingsID, fx.aliceToken,
			`{"default_space_id":"`+fx.aliceSpaces[domain.SpaceProName]+`"}`, http.StatusOK),
	})
}
