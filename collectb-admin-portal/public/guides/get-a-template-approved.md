# Get a template approved

A template defines one collectible: its name, artwork and how many copies can ever exist.

You need the **Brand Editor** or **Brand Admin** role. Approving and publishing need a **Brand Admin** who did not write the template.

## Create it

1. Open your brand's **Catalog** tab and select the collection's row. Its templates appear below.
2. Choose **New template**.
3. Fill in **Code**, **Display name** and **Edition size**, the fixed number of copies.
4. Fill in **Metadata schema version** and **Metadata URI** (an `https://` or `s3://` address).
5. Optionally choose a **Rarity** and artwork. A template without a rarity is never drawn into packs.
6. Choose **Create template**. It is now `DRAFT`.

## Send it for review

1. In the template's row, open the **⋮** menu.
2. Choose **Submit for review**. The status becomes `READY FOR REVIEW`.

You can do this while the collection is still waiting for its own review.

## Approve it (another Brand Admin)

**The collection must be approved first.** The **Review…** button shows before that, but approving is refused.

You cannot approve a template that you created or last edited.

1. Open the **Review queue** tab.
2. In the template's row choose **Review…**.
3. Choose **Approve**, or write a comment and choose **Request changes**.

If changes are requested, open **View details** to read the comment, choose **Edit**, save, and submit again.

## Publish it

1. In **Review queue**, choose **Publish** in the template's row. The status becomes `PUBLISHED`.

## What can no longer change

- The edition size is fixed from approval.
- A published template cannot be edited. To make a similar one, use **Clone**, which creates a new draft, while the collection is not yet published.
- **Retire** withdraws a published template.

See also [Create a collection](/help/create-a-collection).
