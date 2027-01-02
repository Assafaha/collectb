# Read the audit log

The audit log shows who signed in, who changed accounts, roles, brands and templates, who issued a card directly, and who was refused. Nobody can change or delete an entry.

You need a **platform-wide** role with the right to read the log, such as **Platform Admin**. Looking at the log is recorded in it too.

## Find an entry

1. Choose **Audit log** in the menu, under **Platform Admin**. The newest entries come first.
2. Fill in what you know:
   - **What happened**: for example `Sign-in failed` or `Template approved`.
   - **Who (id)**: the whole id of the person who did it. For somebody in **Users**, use the links described below.
   - **About** and **Its id**: the account, role, brand or template it was done to. An id needs a choice in **About**.
   - **From** and **Before**: your own local time.
3. Choose **Search**. **Clear** shows everything again.
4. Choose **Load older entries** to go further back.

## Start from a person

Open **Users**, then **Details** in the person's row. Under **In the audit log** there are two links:

- **everything they did** lists what the person did, such as signing in or giving somebody a role.
- **everything about this account, with failed sign-ins** lists changes to the account, sign-ins and failed sign-ins, and each time an administrator opened its details, so also when you did just now.

The page says above the entries whose they are. **Clear** shows everybody's again. If a collector was suspended, reinstated or closed, see below.

## Open one entry

Choose **Details** in its row, or press Enter on the row. The table shows only the first part of an id; here you see it whole. You also see the IP address, the browser, and what changed. **Show everything they did** and **Show everything about it** search on from there.

## Good to know

- People are shown as ids, not names, so that the log holds no personal data beyond the IP address.
- A failed sign-in says `Not known` under **Who**: only the account that was tried is certain. To see the failed sign-ins of an account, choose **User** in **About** and put its id in **Its id**.
- A suspended, reinstated or closed collector is found under **Collector** in **About**, with the collector's own id.
- The reason `LIMITED` means that the platform had stopped checking passwords for a while, after several wrong ones.
- The browser line is what the visitor's program said about itself. It can be made up.
