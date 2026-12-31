---
status: accepted
---

# Make the SBOM from the built product

Each product needs a list of its libraries (an SBOM), so that a scanner can compare them with public fault data. Tycho reads
the libraries from the target platform and not from the poms. Thus we make the SBOM from the built product, and not from the
Maven build.

## Considered options

- **The CycloneDX Maven plugin with the Tycho extension.** It reads the Maven build. In a test, it failed on the target
  platform module. On the distribution module, it mixed all five products. It listed items that are not bundles of a product,
  and it did not list commonmark as a library.
- **The SBOM generator of Tycho (`tycho-sbom-plugin`).** It reads the folder of one built product. In a test with Tycho 5.0.4,
  it listed all 45 bundles of the main product and the two commonmark jars in the chatbot bundle. We selected this option.

## Consequences

- The SBOM describes what we deliver, with one file for each product.
- The products must be complete before the generator runs. Thus the generator is in a profile of the distribution module,
  after the step that changes `config.ini`.
- The raw result is not sufficient. The generator writes itself as the subject, includes local paths, and uses the names of
  the bundles. A scanner then misses faults. The tool `tools/sbom` corrects this (see [sbom.md](../sbom.md)).
- The generator comes from an Eclipse server that publishes only nightly builds. The profile pins one build, and the normal
  build does not use it.
