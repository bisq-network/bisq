# Links in popups

## Scope

A popup of the desktop application turns a link tag in its message into a numbered link below the
message. A click on such a link opens the system browser, outside of Tor, without the confirmation
popup which other links show. This specification defines which link tags become links. It applies to
the message of every popup and to the error message of the update download window.

## Terms

- **Link tag**: the text `[HYPERLINK:<link>]` in a message, with `HYPERLINK` in upper case. A link
  tag which becomes a link is replaced by the number of the link, for example `[1]`.
- **Own text**: a text of the resource bundle of the application (`displayStrings`) in the language
  of the user, as the application shows it.
- **Text of others**: text which the application did not write, for example the payment method ID
  and the account data which the trade peer reveals, or the reason in a reject message of a Bitcoin
  node. The error of a trade, of an offer or of a transaction broadcast can contain text of others,
  for example in the message of an exception.

## Rules

1. A link tag in a message becomes a link only if one of the own texts contains the same tag. Every
   other link tag stays in the message as plain text and creates no link.
2. An own text writes each of its link tags literally: a link tag contains no placeholder for a
   value, and the code does not build link tags.

## Rationale

- The popup reads the link tags of its final message, after the application inserted values into
  its text. Without rule 1 others could add a link with any address to a popup of the application:
    - the trade peer, with the payment method ID of the account data which it reveals, as the error
      of the trade quotes up to 50 characters of it, or with other data which an error quotes;
    - a Bitcoin node, with the reason of a reject message, which the wallet puts into the error of a
      trade, into its warning about a rejected transaction and into the warning about a failed BSQ
      transfer.

  A click opens the address in the system browser outside of Tor. The server learns the IP address
  of the user and can link it to the trade with a token in the address, or show a phishing page
  behind a link which looks like a part of a message of the application.
- The alternative is to change the link tags in each text of others before it goes into a message.
  That depends on every place which builds a message. Errors are built from the messages of many
  checks, they reach more than ten popups through the error of a trade, the error handlers of the
  trade protocols and the warnings of the wallet, and some popups add an own link after the error.
  Every message passes the popup, and the link tags of the own texts are a fixed set, so rule 1 is
  checked there. It also covers messages which later changes add.
- Rule 2 keeps rule 1 complete for own texts: a tag with a placeholder or a tag built in code is not
  found among the own texts. A violation of rule 2 therefore removes a link, but it cannot add one.
- The links below a message open without a further confirmation. Popups are shown one at a time, so
  a confirmation popup would only appear after the user closed the popup with the link, and each
  link shows its full address. By rule 1 such a link always has an address which an own text links.

## Compatibility

Desktop only. No network message and no persisted data changes. A link tag in text of others which
no own text contains is shown as text, for example `[HYPERLINK:https://example.com]`. A link tag in a private notification,
which the developers sign, becomes a link only if an own text contains it.

## Known gaps

- Text of others is still a part of the message. It can contain line breaks, and it is cut together
  with the message at the maximum length of the message.
- The error of a trade can quote text of others, for example up to 50 characters of the payment
  method ID which the trade peer reveals, or the reason of a reject message of a Bitcoin node. It is
  shown as plain text.
- Text of others can contain a link tag of an own text, and that tag becomes a link as well. Rule 1
  limits the address, not the origin of the tag: the author can only choose among the addresses
  which the own texts link, and cannot add a token or any other address. It can still put a link
  into a popup whose own text has none, also to a page of others which an own text links, for
  example `https://bluedollar.net/` or `https://www.zellepay.com/get-started`, which fit into the
  50 characters of a payment method ID. An own link after such a tag gets the next number. Each
  number stays at the place of its tag, so the own text still refers to its own link. Removing the
  gap requires that a popup knows which parts of its message are own text and takes links only from
  those: each place which builds a message from an own text and text of others would pass both
  apart instead of one formatted text. That changes the formatting of texts and every popup which
  shows an error, so it is left to a decision of the developers.
