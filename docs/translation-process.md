# Translation Process

### Overview

Bisq is offered in multiple languages. Translations are managed with Transifex online software.

User facing texts **must not** be hardcoded in the source code files.

English is the base language for translations.

### Adding or changing English texts

Being a base language English is managed directly in the project.

Edit `core/src/main/resources/i18n/displayStrings.properties` to add or modify English texts.
Mind the chapters. Fit your entry properly.

If a change makes the existing translations of a text wrong, for example because the text now shows another input
format, give the text a new key. The translations of the old key are then no longer shown, and the text appears in
English until it is translated. Transifex can keep the translations of a key whose English text changed.

Once the change is merged into `master` and Build Bisq passes, GitHub Actions publishes the English source to Transifex.
Contributors can translate the new strings in Transifex or review a localization PR on GitHub.

### Adding or changing texts in other languages (non-English)

Community translations are managed with [Transifex](https://www.transifex.com/).
Sign up, find `bisq-desktop` project, and join the team.
Once accepted, you will be able to edit translations.

The entry must exist in English to be available for translation. 

To make translations effective in the project you need to install the Transifex client and run the script to pull the updates.
This is described below.

### Publishing merged strings to Transifex

After Build Bisq passes on an upstream push to `master`, the **Sync merged strings** job checks the existing
`bisq-desktop.displaystringsproperties` resource. When the English file, Transifex mapping or sync workflow changes,
the job compares the complete English key/value set with Transifex. If they differ and the merged source is still
current on `master`, it uploads the source and downloads it again to verify it before publishing locale changes.
Git is the source of truth for English, including key removals.

For each changed locale, the job uploads only keys changed by the push and skips values superseded on `master`.
If a translation has diverged from its previous Git value online, the job reports the conflicting key. Reconcile it
with the translator before retrying. The Transifex export can contain an empty entry for an untranslated string.
When Git adds a locale key or replaces an English fallback, the job can fill that empty entry.
An editor can still update a string between the online check and the upload. The job downloads each uploaded locale
again to verify the result. Re-running the failed job skips values already in sync.

The original publication of [PR #8271](https://github.com/bisq-network/bisq/pull/8271) stopped on an empty entry.
The master push that introduces its reviewed reconciliation file retries this merge with the repaired workflow.
The recovery can fill the verified empty warnings and preserves 19 existing online translations by comparing their
exact value hashes. A different nonempty value requires another review. To verify or retry this recovery, use
**Recover translations from Bisq PR 8271** in that master build.

### Configure the GitHub environment

A repository administrator sets this up once, before the first publishing run.

1. Open [bisq-network/bisq → Settings → Environments](https://github.com/bisq-network/bisq/settings/environments).
   Select `transifex` or choose **New environment**, enter `transifex`, and click **Configure environment**.
2. Under **Deployment branches and tags**, choose **Selected branches and tags**. Click **Add deployment branch
   or tag rule**, select **Branch**, enter exactly `master`, and click **Add rule**. Leave **Required reviewers**
   off for unattended publishing after the build passes.
3. Under **Environment secrets**, click **Add secret**. Name it `TX_TOKEN`, paste the Transifex API token and click
   **Add secret**. Its account needs permission to read the resource and upload both English and translations in
   `bisq-desktop`. Store the token only in this environment.
4. In the push history of upstream `master`, find the **most recent push** that changed the English file,
   `core/.tx/config` or `.github/workflows/sync_transifex.yml`. This includes a revert. In **Actions → Build Bisq**,
   open the run for that push's head commit. Wait for any later sync attempts (including queued jobs and reruns)
   to finish, then recheck the push history. If a newer push changed any of those three inputs, use its run.
5. In the selected run's upload job, look for `Verified the current English source in Transifex.` The sync script
   targets `bisq-desktop.displaystringsproperties` explicitly. The message confirms that resource's English values
   at the time of readback. A pending, failed or skipped source check leaves publication unconfirmed. Locale-only
   pushes report results for the changed locales.

GitHub Actions owns English publication. If the project has a separate Transifex GitHub integration publishing the
same English resource, coordinate its retirement when enabling this workflow to keep one publisher.

### Installing the Transifex client command-line tool

You'll find a detailed guide [how to install the Transifex client](https://docs.transifex.com/client/installing-the-client) on the Transifex page. 

The Transifex Bisq project config file is included as part of the repository. It can be found at `core/.tx/config`.

### Synchronising translations

We've prepared a script to update the translation files with the Transifex client command-line tool.

 * Run [update_translations.sh](https://github.com/bisq-network/bisq/blob/master/core/update_translations.sh)
 
Synchronization output expected:
 
 * All translation files in [i18n directory](https://github.com/bisq-network/bisq/blob/master/core/src/main/resources/i18n) have been updated.

Go over the changes if there are any obvious issues (Transifex had once a problem which caused a rewrite of certain keys)
and commit and push them to master.
