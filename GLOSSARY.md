# OSGi DS demo

The words of this project for the tools, the chat and the settings of the chat. Use these words in code, issues and documents.

## Language

### Tools

**Tool result**:
What one tool call gives back: a text, a mark that tells if the call failed, and the sources.
_Avoid_: outcome, response

**Source**:
A document that a tool result used.
_Avoid_: citation, reference

### Chat

**Model endpoint**:
The server that answers the chat, embedding and model list requests. It is OpenRouter or a local server.
_Avoid_: backend, provider, OpenRouter API

**Conversation**:
The messages that the model gets, in sequence.
_Avoid_: chat history

**Turn**:
One user message and all that follows it, until its answer or its failure.
_Avoid_: exchange, round

**Step**:
One chat request to the model endpoint in a turn. A turn has one step or more.
_Avoid_: turn, iteration

### Settings of the chat

**Session model**:
The model that the user selected for this run only.
_Avoid_: selected model, current model

**Saved model**:
The model in the settings file.
_Avoid_: default model
