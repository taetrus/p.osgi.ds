# Converts the finished SBOMs of the products to one snapshot for the dependency submission API of GitHub (docs/sbom.md).
#   jq -n -f .github/dependency-snapshot.jq distribution/target/sbom/*.cdx.json
# GitHub Actions sets the variables GITHUB_*.

# GitHub knows only public libraries. Our own bundles have a p2 address. A library with no public identity has the reason.
# The command finish of tools/sbom writes both (SbomEntry.java).
# If a library has no address and no reason, jq stops with an error, so that no library goes away silently.
def is_public:
  all(.properties[]?; .name != "sbom:no-public-identity") and (.purl | startswith("pkg:p2/") | not);

# The public libraries of a product or a bundle, also the hidden ones. A library is indirect if it is inside a different
# public library, and that library names it. A library inside our own bundle is direct.
def libraries($relationship):
  .components[]?
  | if is_public then
      { package_url: .purl, $relationship, scope: "runtime", dependencies: [.components[]? | select(is_public) | .purl] },
      libraries("indirect")
    else
      libraries($relationship)
    end;

{
  version: 0,
  # A new snapshot replaces the previous one only if the correlator and the name of the detector stay the same.
  job: {
    correlator: "sbom-of-the-products",
    id: env.GITHUB_RUN_ID,
    html_url: "\(env.GITHUB_SERVER_URL)/\(env.GITHUB_REPOSITORY)/actions/runs/\(env.GITHUB_RUN_ID)"
  },
  detector: {
    name: "tools/sbom",
    version: "1",
    url: "\(env.GITHUB_SERVER_URL)/\(env.GITHUB_REPOSITORY)/blob/main/docs/sbom.md"
  },
  sha: env.GITHUB_SHA,
  ref: env.GITHUB_REF,
  scanned: (now | todate),
  # One manifest for each product, so that GitHub shows each product of a library.
  manifests: (
    [inputs | {
      name: .metadata.component.name,
      # The product definition. Only the main product has a file with a different name.
      file: { source_location: ("distribution/" + (.metadata.component.name | if . == "com.kk.pde.ds.product" then "p2.product" else . end)) },
      # A library can be in a product more than one time. "direct" comes before "indirect".
      resolved: ([libraries("direct")] | group_by(.package_url) | map(min_by(.relationship)) | INDEX(.package_url))
    }]
    | INDEX(.name)
  )
}
