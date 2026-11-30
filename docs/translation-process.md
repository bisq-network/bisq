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

Once your changes get merged the Transifex will sync itself with GitHub.

For other languages, contributors can translate in Transifex or review a localization PR in GitHub. The English source sync remains separate from translation uploads.

### Adding or changing texts in other languages (non-English)

Community translations are managed with [Transifex](https://www.transifex.com/).
Sign up, find `bisq-desktop` project, and join the team.
Once accepted, you will be able to edit translations.

The entry must exist in English to be available for translation. 

To make translations effective in the project you need to install the Transifex client and run the script to pull the updates.
This is described below.

### Uploading merged translations

After Build Bisq passes on an upstream push to `master`, GitHub Actions uploads the changed translations to the existing
`bisq-desktop.displaystringsproperties` resource. A repository administrator must create a `transifex` environment
restricted to the `master` branch and set its `TX_TOKEN` secret to a credential with translation upload access.
The workflow uses the existing Transifex codes, including `pt_BR`, `pl_PL`, `th_TH`, `zh_CN` and `zh_TW`.

After acquiring its upload slot, the job skips keys whose source or translation has been superseded on master.
It checks the English source in Transifex before uploading each change. If an online translation has diverged from
its previous Git value, the job reports the conflicting key. A previous English fallback may replace a missing online
translation. Reconcile it with the translator before retrying. Entries
outside the Git changes are omitted from the upload. An editor can still change a string between the online check and
the upload. After each upload the job downloads the locale again and verifies the changed values. Re-running a failed
job skips values already in sync. English source changes and deletions continue through the existing source integration.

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
