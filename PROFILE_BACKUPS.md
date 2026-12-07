# Back up and restore app copies

Use one rooted Neo Backup in Android user 0. Open an app and tap **Backup**.
Each checkbox identifies both a copy and a data type. To back up only a clone,
uncheck the current profile and check **Data** for the clone. To save three
copies, check the types you want for all three. If an app is installed only in
another profile, search Home for its exact package name and tap **Find … in
other profiles**. Unlock the source profiles first.

Each selected copy creates an ordinary generation in the configured backup
folder. It uses the same `.properties` file, tar files, compression, encryption,
and history controls as any other Neo backup. The source user is recorded in
its generation name and properties. Revisions are counted **per app and source
user**; a limit of one keeps one generation from each user, not one for the
entire package. APK code is shared by Android users. Selecting APK includes it
in that copy’s generation.

To restore, select the **history entry** first. In **Restore to**, select the
**destination** and the data types to replace, then confirm. A backup from user
10 can go into 0, 10 or another user with that app installed and unlocked. The
source copy need not exist. CE data, device-protected data, external data, OBB
and media use the destination’s paths and ownership. Data-only restore does
not install or change shared APK code. APK installation is available only in
the current profile. Multi-copy selection is a manual per-app action; ordinary
schedules and bulk actions run in the hosting user.

Generation directories end in `-user_<id>`. If you previously used a build
that wrote `neo-profile-backups-v1`, its snapshots still appear in the app’s
history. Select one and restore it to a compatible copy; it is decoded in
private temporary storage before the ordinary restore. Neo never writes a new
backup into that folder or deletes its contents during normal retention.

If a copy is missing, check its unlock state and that the app is installed
there. The profile picker is for ordinary apps, not system or shared-UID
packages. If an operation fails, **Logs → Share** exports the selected log;
include the source user, generation date, destination user and selected types
when reporting a problem.
