# Activity integration

Use the [project setup guide](README.md) to start HealthTrack. For isolated practice data, run `bash start.sh demo`.
For MySQL, use the same database as the rest of the project. The old standalone activity table used temporary identities and different timestamp columns. Keep that database separate.

Register at http://localhost:8080/register, choose PATIENT, then log in using that email and registration password. The old standalone `shaniza` login is not used here.
Open My activity records on the patient dashboard. Verify add, edit, date filtering, delete, negative input rejection, and persistence after restarting. Register a second patient to check isolation. Provider and admin accounts must not access /activities.

## Changes for review
- Added ActivityLog extending shared BaseEntity, with a required User association and patient foreign key, plus optimistic locking.
- Added patient/date-range repository queries, create/read/edit/delete service and forms, inclusive activity summaries, and escaped Thymeleaf pages.
- Derived ownership from CurrentUserService and persisted PATIENT role; browser-supplied patient IDs are ignored.
- Added patient-only /activities security rule and dashboard link.
- Added 14 activity integration tests for CRUD, validation, ownership, CSRF, output escaping, role restrictions, dashboard navigation and summaries.
- Preserved existing login, registration, pom.xml, application.properties, wrapper and group tests.

## Analytics handoff and limits
ActivityService.summary(start,end) returns the current patient's totals and average steps per calendar day, including zero-entry days. Repository queries expose patient/date-range data for the analytics member. Provider analytics must first enforce the consent member's guard; no provider access has been added here. Nutrition, consent, goals and charts are outside this activity change.
The code is support material: review, understand and adapt it in accordance with your course's AI-use rules; disclose assistance as required.
