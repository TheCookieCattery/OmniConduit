# OmniConduit

Cache-optimized AI chat, planning, and coding environment for Android and desktop, with support for long chats and source citations.
A private workshop on your phone or computer. Talk with an AI, plan a small tool, have the AI build it, and try it on the same device.

<a class="about-link" href="https://ko-fi.com/thecookiecattery">**Support**</a> me with a coffee, or a can for the cats if the app helps you in some way.

<table>
<tr>
<td width="50%">
<img src="Example/cite.jpg" alt="Cite mode">
<br>
Cite marks the sentences in the source and page.
</td>
<td width="50%">
<img src="Example/code.jpg" alt="Onboard micro-app">
<br>
An onboard micro-app, running inside OmniConduit.
</td>
</tr>
</table>

Cite marks the sentence it used, and names the source and page.

An onboard micro-app, running inside OmniConduit.

# What you can do
**Chat** is everyday talk. Attach a file or a photo, turn web search on or off, and choose how long and how careful the reply should be. For a long thread with one ongoing thread — a role-play, a serial, a project you keep coming back to — turn on Continuity. On a blank chat, press and hold the empty Send button. Continuity keeps a running summary of what still matters, so later replies stay on the same track.

**Cite** is for when the answer has to come from papers you supplied: a PDF, a text file, or a page you added to that chat. It names the source and the page, and it refuses if the material is not there. Use it for “what does this document say?” 
Do not use it for general questions, brainstorming, or anything that needs the open web. Attach the document and discuss in Chat mode instead. Will spend more tokens for accuracy.

**Plan** turns an idea into a brief: goal, features, how it should look, and limits. It does not build the micro-app. When the brief looks right, hand it to Code.

**Code** builds one micro-app from that brief. A micro-app is a single small page that runs inside OmniConduit. You can save it on this device and export a copy.

# Set up the recommended route

OmniConduit does not sell AI access. You paste your own API keys. As of mid November 2026, Deepseek and Tavily is the recommended setting.

1. **Create a DeepSeek API key at platform.deepseek.com.** Sign up, open API keys, and create one. DeepSeek bills by use, so the key will not answer until that account has credit. A tiny amount is sufficient for many chats. As of November 2026, DeepSeek flash model produces about 2000 chats at about two thousand words and 400 micro-apps of medium complexity with $5 credit. Number varies with chat length and complexity and these are ballpark estimates.
2. **Create a Tavily API key at tavily.com.** The plan includes a free monthly allowance and does not ask for a card as of November 2026. Copy the key from the dashboard.
3. **Paste both keys into OmniConduit when it asks, or later in Settings.** DeepSeek is the AI. Tavily is web search. You can skip Tavily and use only the AI provider’s own search, if that provider has one.
4. **You can also use other API keys from other AI providers.** Consult with a free AI (e.g. Deepseek free chat)  if you have problems signing up for an API key from an AI provider.

# Quick start: make a micro-app
1. Open a notepad example, or start in Plan and describe what you want.
2. Send it and read the brief.
3. Press and hold the Send button while text area is empty when the app says it is ready handing the brief to Code. Code writes the micro-app and runs it.

# Running what you made
From the run screen you can go back to Code, reload, rotate, save, star, delete, export, or import. Import only accepts a real page file, not a random document.
Saved micro-apps stay on this device. Export, or the phone’s share sheet, is how you keep a copy somewhere else.

# Worth knowing
- Your chats, files, and API keys stay on that device. **Use OmniConduit only on a device you trust.**
- In Cite, Send stays blocked until every source has been read. A book icon means it is still reading. Closing the app stops that reading; you can resume later.
- Any cost shown in the app is an estimate, not your provider’s bill.
- Starred chats are kept. Unstarred chats can be deleted after a number of days you set (90 by default).
- Clearing site data, uninstalling, or resetting storage erases what is on this device. Export anything you want to keep.
- There is no sign-in, and no sync between devices. Should you need a particular chat on another device, you can draft a document or export by officedoc function.

# Contributions

You are welcome to clone or fork this repo and experiment with your own copy.

If something is broken, or you want a feature, please open an Issue. I read those and will add it when it fits the project. 
I am not taking pull requests for now and would rather make the changes myself.

