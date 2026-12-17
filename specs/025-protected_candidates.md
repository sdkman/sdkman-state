---
id: "025"
title: "Protected Candidates"
status: draft
created: 2026-12-17
depends_on: ["018", "021"]
amends: ["018", "021"]
---

# Protected Candidates

[`018-community_role.md`](018-community_role.md) lets the community role change every
candidate, and leaves keeping it off the ones it must not touch to `sdkman-contrib`'s allowlist.
[`021-java_supersession.md`](021-java_supersession.md) took java's versions and tags away from it,
but java's registry entry is still open: the community role can rewrite java's name, description
and website, and could delete it if java ever had no versions.

Four candidates now need State itself to refuse the community role. `java` belongs to DISCO.
`sdkcli` and `sdkrs` are the two SDKMAN CLIs: their `stable` and `latest` tags already gate every
CLI beta and set the default promote target, which becomes the version every installed CLI
self-updates to; once Broker 2 serves CLI downloads from State, their rows' URLs are what those
CLIs download. `contrib` is
`sdkman-contrib`'s own CLI. Each is released by its own vendor login, never by the community
role. Today only `sdkman-contrib`'s allowlist keeps the community role off `sdkcli`, `sdkrs` and
`contrib`, so one added line in that repo would open them.

This feature makes the four **protected candidates**: the community role is refused every write
to them.

*Reference: phase 3 of the SDKMAN datastore migration, a gate before Broker 2 serves CLI
downloads from State; grilled 2026-12-17. Builds on [`018-community_role.md`](018-community_role.md)
and [`021-java_supersession.md`](021-java_supersession.md). Where earlier specs conflict, this one
wins.*

## Behaviour

**The protected candidates are a fixed set:** `java`, `sdkcli`, `sdkrs` and `contrib`. The set is
a rule in code, not data, so it cannot be edited through the API, go stale or fail to load. A name
is protected whether or not it is registered.

**The community role is refused every write to a protected candidate.** That covers its versions,
its tags and its registry entry. The refusal is `403` with the body used today for a vendor writing
outside its scope:

```json
{"error": "Forbidden", "message": "Not authorized for candidate: sdkcli"}
```

**Only the community role is affected.** The admin may still do everything it does today, and a
vendor still writes exactly the candidates in its scope, protected or not. The CLIs and `contrib`
release through vendor logins, so their releases are unaffected.

**Other candidates are unchanged.** The community role may still change every candidate that is not
protected, as 018 says.

**Existing errors keep their precedence.** On `POST`/`DELETE /versions` and the tag routes, a
request that fails validation, including the registry check on `POST /versions`, still gets its
`400` before the role is considered. `POST`/`DELETE /versions/java` still check the role first, so
the community role gets `403` whatever the body. On `/admin/candidates`, the `401` for a role the
route does not admit still comes first. For the community role, the body is then validated (`400`)
before the protected check (`403`). java on the generic routes keeps the `400` that points every
caller at `POST /versions/java` or `DELETE /versions/java`. So a protected candidate's
`403` is what a community write gets when its body is otherwise valid. The `403` does come before
the `409` that refuses to delete a candidate with versions: the community role deleting a protected
registry entry gets `403` whether or not the candidate has versions.

**Refusals are not audited.** A refused write leaves no `vendor_audit` row, as today.

## API Contract

No new routes and no new response bodies. The community role's access becomes:

| Route | Protected candidate | Other candidates |
|---|---|---|
| `POST /versions`, `DELETE /versions` | `403` (java: `400`, as today) | allowed |
| `POST /versions/tags`, `DELETE /versions/tags` | `403` | allowed |
| `POST /versions/java`, `DELETE /versions/java` | `403`, as today | not applicable |
| `POST /admin/candidates` | `403` | allowed |
| `DELETE /admin/candidates/{candidate}` | `403` | allowed |
| `/admin/vendors` (all) | `401`, as today | `401`, as today |

`POST /admin/candidates` answers `403` here, not the `401` the `/admin` routes give a role that may
not use them at all: the community token is valid on the route, and the candidate is what is
refused.

This amends 018's §Behaviour paragraph "It may change every candidate", its rule 3 ("No candidate
is refused, whatever any vendor's scope says"), its API contract rows for the community role and its
acceptance criterion "No other candidate is refused to the community role". It extends 021's refusal of the community role to java's registry entry.

## Rollout

No data change and no configuration. `sdkman-contrib` applies community requests only to the
candidates in its allowlist, and none of the four is in it, so no live caller is refused.

**Proof.** Acceptance tests are the proof. No Live write is attempted. After the deploy, a
read-only check proves it is live: `https://state.sdkman.io/openapi/documentation.yaml` documents
the community role's `403` on `/admin/candidates`. The step 7 gate is ticked only on that answer.

**Rollback.** Redeploy the previous release. The community role may again write `sdkcli`, `sdkrs`
and `contrib`, and java's registry entry; nothing already written changes. A rollback reopens both
CLIs' rows and tags to the community role while their release workflows read them: disable
`sdkman-contrib`'s apply workflow until the fix is redeployed.

## Examples

```gherkin
Feature: Protected candidates

  Scenario Outline: The community role cannot post a version of a protected candidate
    Given "<candidate>" is registered
    When the community role posts a valid version of "<candidate>"
    Then the response status is 403
      And the error message is "Not authorized for candidate: <candidate>"
      And no version of "<candidate>" was written

    Examples:
      | candidate |
      | sdkcli    |
      | sdkrs     |
      | contrib   |

  Scenario: The community role cannot move a CLI's stable tag
    Given "sdkrs 0.8.1" exists for LINUX_X64
    When the community role tags "sdkrs 0.8.1" for LINUX_X64 "stable"
    Then the response status is 403
      And the tags of "sdkrs" are unchanged

  Scenario: The community role cannot rewrite java's registry entry
    When the community role posts a candidate "java" with a new description
    Then the response status is 403
      And java's registry entry is unchanged

  Scenario: The community role cannot register an unregistered protected name
    Given "contrib" is not registered
    When the community role registers the candidate "contrib"
    Then the response status is 403
      And "contrib" is not registered

  Scenario: The community role cannot delete a protected registry entry
    Given "sdkcli" is registered with no versions
    When the community role deletes the candidate "sdkcli"
    Then the response status is 403
      And "sdkcli" is still registered

  Scenario: A protected entry with versions is still refused
    Given "sdkcli 5.24.1" exists for UNIVERSAL
    When the community role deletes the candidate "sdkcli"
    Then the response status is 403
      And "sdkcli" is still registered

  Scenario: An invalid body is still a 400
    When the community role posts "sdkcli" with the version "not a version"
    Then the response status is 400

  Scenario: The CLI's vendor login still releases
    Given "sdkcli" is registered
      And a vendor whose scope is "sdkcli"
    When it posts a valid version of "sdkcli" with tags ["latest"]
    Then the response status is 204

  Scenario: The community role still writes ordinary candidates
    Given "tomcat" is registered
    When the community role posts a valid version of "tomcat"
    Then the response status is 204
```

## Out of Scope

- Changing what admin or vendor tokens may do.
- Making the protected set configurable or data-driven.
- Refusing the community role on candidates in a vendor's scope generally.
- `sdkman-contrib`, which needs no change.
- Auditing refused writes.

## Acceptance Criteria

- [ ] The protected set is `java`, `sdkcli`, `sdkrs` and `contrib`, fixed in code
- [ ] The community role gets `403` with the Forbidden body on `POST` and `DELETE /versions` for `sdkcli`, `sdkrs` and `contrib` when the body is otherwise valid
- [ ] The community role gets `403` on `POST` and `DELETE /versions/tags` for all four
- [ ] The community role gets `403` on `POST /admin/candidates` and `DELETE /admin/candidates/{candidate}` for all four, registered or not, and the delete's `403` comes before the `409` for a candidate with versions
- [ ] A refused write changes nothing and leaves no `vendor_audit` row
- [ ] Where a route validates before checking the role today, an invalid body still gets its `400`; java on `POST`/`DELETE /versions` still gets its `400` for every role; the java routes and the `/admin` `401` keep their role-first order
- [ ] Admin access is unchanged on every route, protected candidates included
- [ ] A vendor with a protected candidate in its scope still writes it; vendor access is otherwise unchanged
- [ ] The community role still writes versions, tags and registry entries of candidates that are not protected
- [ ] OpenAPI adds a `403` response to `POST /admin/candidates` and `DELETE /admin/candidates/{candidate}`, and every description that says the community role may write any candidate but java, or is admitted to the candidate routes, names the four candidates it is refused
- [ ] All quality gates pass (`./gradlew check`)
