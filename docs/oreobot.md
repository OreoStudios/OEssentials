# OreoBot (Discord)

OreoBot shows OEssentials in Discord:

- chat in both directions, joins, quits, deaths, advancements, server start and stop
- `/mc players`: who is online on every server (vanished players are left out)
- account links: `/mc link` in Discord gives a code for `/discord link <code>` in the game
- `/mc profile`: a menu with one page per module, for the linked player

## Connecting

Pick one in `config/chat-messaging/chat-format.yml`:

| | RabbitMQ | WebSocket |
|---|---|---|
| Plugin | `MongoDB_rabbitmq.enabled: true` and its `uri` | `oreobot.websocket.enabled: true`, `url`, `token` |
| Bot (`chat_bridge`) | `rabbitmq_uri` | `websocket_port`, `websocket_token` |
| Needs | a RabbitMQ server | a port of the bot that the Minecraft servers can reach |

The token is any text of at least 16 characters, the same on both sides. Use `wss://` behind a
reverse proxy when the bot is not on your own network. With the WebSocket the bot also passes chat
on between your servers. Set `minecraft.oessentials: true` in the bot. If neither connection
answers, the bot asks over RCON.

## Account links

Over the WebSocket the bot keeps the links, and the servers ask it. Nothing else is needed. This
needs OEssentials 7.1.11 and a bot with the same feature.

Over RabbitMQ the bot and the servers must share them: `discord.link_backend: mongodb` in
`config.yml` and `minecraft.link_backend: mongodb` in the bot, with the same database. A server set to
`mongodb` also uses it when it is connected over the WebSocket.

Everybody who can use the RabbitMQ server can ask it for profiles, so keep it private.

## Pages

Overview, economy, homes, inventory, ender chest, vaults, playtime rewards, daily rewards, kits,
auctions, orders, trade, teleports, custom recipes, chat, mail, sanctions, display and statistics.
The page of a disabled module is not shown. Kits, playtime rewards, recipes and display depend on
permissions or the running game, so they need the player to be online.

The inventory page follows the game: the bot looks every 3 seconds and changes the message when
something changed, for 5 minutes. Other pages have a **Live** button.

Players see their own profile, admins of the bot everybody's. The text of mails and the ignore list
are only shown to the player. IP addresses and staff notes are never sent.

## Chat channels

Without `chat_bridge.mc_channel_id` the bot posts every channel that all players can read, and
writes in the default channel. Channels with a `view_permission` and those with a range stay in the
game unless `mc_channel_id` names them.

## Adding a page

A page is one method in `discord/internal/profile/ProfileSections.java` and a line in `all()`. The
bot shows whatever pages it receives.

## Protocol

Messages use the format of the `chat_sync` exchange. For the bot there are also:

| Message | Meaning |
|---|---|
| `CTRL;;EVENT;;<server id>;;<uuid>;;<kind>;;<server>;;<name>;;<text>` | something happened in the game (last three in base64) |
| `CTRL;;ASK;;<id>;;<queue>;;<question>` | a question over RabbitMQ; `ANSWER;;<id>;;WAIT` and `ANSWER;;<id>;;<json>` go to that queue |
| `ASK;;<id>;;<question>`, `ANSWER;;<id>;;<json>`, `PING`, `PONG` | the same over the WebSocket |
| `CTRL;;LINK;;<id>;;<uuid>[;;<code>;;<name>]` | asks for the link of a player, or links the player with a code (name in base64); WebSocket only |
| `LINKED;;<id>;;<discord id>` | the answer; empty without a link or with a wrong code, `error` when the bot could not do it |

Questions are `players` and `profile <uuid> <self|staff> [page]`. Older versions ignore them.
