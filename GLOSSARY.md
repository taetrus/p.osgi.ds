# OSGi DS demo

The words of this project for the products and their libraries, the tools, the chat and the settings of the chat. Use these words in code, issues and documents.

## Language

### Delivery

**Product**:
One application that the build delivers, for all its platforms. This project has five products.
_Avoid_: distribution, installation

**SBOM**:
The list of all libraries that one product contains, with the version and the license of each.
_Avoid_: dependency list, bill of materials

**Hidden library**:
A library that a product contains, but that is not a bundle of its own. It is inside a different bundle.
_Avoid_: embedded dependency, transitive dependency

**Library identity**:
The public name and version that fault databases use for a library, for example its Maven name. The name of a bundle is not a library identity.
_Avoid_: coordinates, purl

**Library identity file**:
The reviewed file that records which library a bundle is, and which hidden libraries are inside it. If a bundle or a library has no library identity, the file gives the reason.
_Avoid_: mapping file, override file

**Unidentified bundle**:
A bundle that has no library identity and that nobody reviewed.
_Avoid_: unknown library

**Known fault**:
A security fault of a library that a public database lists for the version in the product.
_Avoid_: finding, issue

**Fault data**:
The local copy of the public database of known faults. It has a date.
_Avoid_: vulnerability database, advisories

**Import kit**:
The folder with the scanner, the fault data and the SBOM generator. A closed network makes and scans SBOMs with this folder and its Maven mirror.
_Avoid_: offline bundle, scanner folder

**Closed network**:
A network with no connection to the internet. Files get into it only as a transfer that a person does.
_Avoid_: air-gapped network, offline environment

**Monthly update**:
The part of the import kit that becomes old: the fault data and its date.
_Avoid_: delta kit, database refresh

**Accepted fault**:
A known fault that the project keeps, with a written reason and a review date. The acceptance ends on this date.
_Avoid_: ignored fault, suppressed fault

**Accepted faults file**:
The reviewed file that contains all accepted faults. It applies to all products.
_Avoid_: ignore list, allowlist

**SBOM page**:
The file that shows SBOMs and their known faults to a person in a browser. It shows one point in time, and it does not change.
_Avoid_: viewer, dashboard, report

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
