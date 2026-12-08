# Publish a Home card

Edit [`site/announcements.json`](../site/announcements.json) and deploy the `site/` directory to your Vercel production site. Open `https://listen-aura.vercel.app/announcements.json` without signing in to verify it serves the new JSON. Users need an Aura build with developer cards once. After that, changes to the feed do not need an APK release. Cards are shown in file order on Home; they are not push notifications.

The default feed is empty. A message only needs `id` and `title`; `body`, `link`, `startsAt`, `expiresAt` and questions are optional. For example:

```json
{
  "version": 1,
  "notices": [
    {
      "id": "community-news-1",
      "title": "What's new in Aura",
      "body": "Here are the latest changes, if you’d like to take a look.",
      "link": { "label": "Read the release notes", "url": "https://github.com/Ai-Chetan/Aura-Music/releases" }
    }
  ]
}
```

## Collect answers in the app

Create a form in **your own Formspree account**. From its public endpoint (`https://formspree.io/f/abcdefgh`), copy just the last part into `formId`. The ID is intended to be public. Never put a private API key, password or an email inbox credential in the feed. Check your provider's submission quota and settings for native clients. Test with one voluntary response and confirm it reaches the form dashboard before announcing a poll.

Add a card like the one below to `notices`. Replace `abcdefgh` with your real ID. Any combination of the four field types works, and a card can also have a link. To use another form provider, omit `fields` and add an ordinary HTTPS `link` to its hosted form instead.

```json
{
  "id": "library-ideas-1",
  "title": "How would you like to organize music?",
  "formId": "abcdefgh",
  "fields": [
    { "id": "uses-tags", "type": "yesNo", "label": "Do you use tags?" },
    { "id": "favorite", "type": "single", "label": "What do you use most?", "options": ["Library", "Search", "Radio"] },
    { "id": "interests", "type": "multiple", "label": "Which ideas interest you?", "options": ["Folders", "Custom sorting", "Smart playlists"], "required": false },
    { "id": "suggestion", "type": "text", "label": "Another idea?", "required": false }
  ]
}
```

**Where do the answers go?** Only tapping **Send response** posts to your configured Formspree form. Look for `notice` (the card ID) and `answer_<field ID>` in its submissions. Multi-select answers are arrays. The app shows a confirmation and hides the card only after a successful submission, or if the user dismisses it. Dismissal does not send a response. This is informal feedback: the device remembers recent dismissals/submissions locally; there is no signed-in voter identity or live results counter. Don't ask for sensitive information.

**Scheduling and edits.** Keep an ID stable for wording fixes. For a new question or a different recipient, use a new ID so a previously dismissed card can appear again. Optional `startsAt` and `expiresAt` take UTC timestamps such as `2027-01-15T09:00:00Z`; expiry is exclusive. To retire a card, remove it from the list (or deploy `"notices": []` to clear all). Removal takes effect at the next successful refresh. Use an expiry for time-sensitive messages.

**Overhead and limits.** Home checks the small feed about once per day on an allowed connection. The last valid feed is usable offline for up to seven days; scheduled expiry still applies. No background worker, database, new SDK, or Vercel Function is needed. Keep the file at or below 64 KiB with at most 20 cards. Use unique IDs of 1–64 letters, digits, hyphens or underscores. A card allows up to eight fields, 2–12 options per choice, and 1,000 characters per typed answer. Fields are required by default. Malformed cards are skipped independently; the first card with a given ID wins. The feed supports plain text and HTTPS links, not HTML or scripts.
