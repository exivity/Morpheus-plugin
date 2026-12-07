# Hypermeter Analytics Plugin for Morpheus

Shows the main figures of your Hypermeter views on a **Hypermeter** page under Morpheus **Analytics**.

## What the page shows

- **View picker**: every saved view in your Hypermeter organization, grouped by space.
- **The view as saved in Hypermeter**: its KPI tiles (with Hypermeter's formatting, comparison and target values), its charts over time, and its tables. Charts show up to 8 series and tables the first 50 rows.
- **Date range**: the view's own default period (for example the latest month with data), presets (last 7 or 30 days, this month, last month, year to date, last 12 months) or custom start and end dates.
- **Data availability**: the first and last dates with data. When the chosen period has none, a button jumps to the latest period that does.
- **Notes from Hypermeter**: when Hypermeter hides values, for example because a total would add up different currencies, the page shows Hypermeter's explanation.
- **CSV download** for each table, and **Open in Hypermeter** to see the full view, including tables that can be expanded further.

The page remembers the last view and date range in your browser.

## Settings

Set these under **Administration > Integrations > Plugins > Hypermeter Analytics**.

| Setting | Example | Notes |
|---|---|---|
| Hypermeter URL | `https://app.hypermeter.com` | |
| Hypermeter Username | `you@example.com` | See the login limits below |
| Hypermeter Password | | |
| Organization | `acme-corp` | The name in your Hypermeter address: `app.hypermeter.com/orgs/acme-corp` |
| Space (optional) | `11111111-…` or a space link | Limits the picker to one space. A link such as `https://app.hypermeter.com/orgs/acme-corp/spaces/11111111-…` also fills in the organization if it is empty. |
| Default Date Range (days) | `30` | Period shown the first time the page opens |

Users need the **Hypermeter Analytics** permission set to *Full* to load figures.

## Login limits

Hypermeter does not offer API keys, and its login server refuses direct username-and-password logins. This plugin therefore signs in the way the Hypermeter web app does, by filling in its login pages from the Morpheus server. As a result:

- Accounts with **MFA** or that sign in through an **organisation identity provider (SSO)** cannot be used.
- A change to Hypermeter's login pages can break the login until the plugin is updated.
- Use a dedicated read-only Hypermeter account, not a person's own account.

Treat this as suitable for demos and pilots. For production, ask Hypermeter for an OAuth client ID and secret (client-credentials grant) with read access to your organization; only `HypermeterClient` needs to change to use it.

## Build

Requires JDK 11–17 and Gradle 7.

```bash
cd hypermeter-plugin
gradle test shadowJar
```

The plugin jar is written to `build/libs/hypermeter-plugin-<version>.jar`. Upload it under **Administration > Integrations > Plugins > Add**.
