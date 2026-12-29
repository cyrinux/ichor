import XCTest
@testable import IchorCore

final class KubeAuthTests: XCTestCase {
    func testTeleportInfoListsItsValuesInOrder() throws {
        let json =
            #"{"method":"teleport","kind":"browser","values":{"kubeCluster":"sample-kube","teleportProxy":"proxy.example.org:443","#
            + #""teleportConnector":"sample-github","teleportCluster":"teleport.example.org"},"signedIn":true,"user":"sample-user","#
            + #""sessionExpires":1700000000}"#
        let info = try JSONDecoder().decode(KubeSignInInfo.self, from: Data(json.utf8))
        XCTAssertTrue(info.isTeleport)
        XCTAssertEqual(info.teleportValues.map(\.key), kubeTeleportValueKeys)
        XCTAssertEqual(info.teleportValues.first?.value, "proxy.example.org:443")

        let partial = KubeSignInInfo(
            method: "teleport", kind: "browser", values: ["kubeCluster": "sample-kube", "teleportConnector": ""])
        XCTAssertEqual(partial.teleportValues, [KubeTeleportValue(key: "kubeCluster", value: "sample-kube")])
        XCTAssertFalse(KubeSignInInfo(method: "oidc", kind: "browser").isTeleport)
    }

    func testDiscoverNeedsSignIn() {
        XCTAssertTrue(
            kubeDiscoverNeedsSignIn(["gcpOAuthClientId", "gcpOAuthClientSecret", "gcpOAuthRedirectUrl", "gcpProjects"]))
        XCTAssertTrue(kubeDiscoverNeedsSignIn([kubeGoogleSignInField, "gcpProjects"]))
        XCTAssertFalse(kubeDiscoverNeedsSignIn(["gcpServiceAccountJson"]))
        XCTAssertFalse(kubeDiscoverNeedsSignIn(["gcpUserCredentialsJson", "gcpProjects"]))
        XCTAssertFalse(kubeDiscoverNeedsSignIn(["awsRegion", "awsAccessKeyId", "awsSecretAccessKey"]))
        XCTAssertFalse(kubeDiscoverNeedsSignIn([]))
        // EKS's IAM Identity Center signs in first; its regions may be left empty.
        XCTAssertTrue(kubeDiscoverNeedsSignIn([kubeAWSStartURLField, kubeAWSRegionField, kubeAWSRegionsField]))
        XCTAssertTrue(
            kubeFieldsComplete(
                [kubeAWSStartURLField, kubeAWSRegionField, kubeAWSRegionsField],
                values: [kubeAWSStartURLField: "https://example.awsapps.com/start", kubeAWSRegionField: "eu-west-3"]))
    }

    func testDiscoverRoleSelection() {
        let choices = decodeKubeSsoRoleChoices(
            #"[{"accountId":"123456789012","accountName":"Production","roleName":"ReadOnly"},{"accountId":"210987654321","roleName":"Admin"}]"#
        )
        XCTAssertEqual(choices.count, 2)
        XCTAssertEqual(choices[1].label, "210987654321 · Admin")
        XCTAssertEqual(kubeRoleSelection(choices), "123456789012/ReadOnly 210987654321/Admin")
        XCTAssertEqual(decodeKubeSsoRoleChoices(""), [])
    }

    func testGcloudSignInIsAMarker() throws {
        // Nothing to type: complete as it is, submitted as its marker, browser first in discovery.
        XCTAssertTrue(kubeFieldsComplete([kubeGcloudSignInField], values: [:]))
        XCTAssertEqual(
            try TalosJSON.decode(
                [String: String].self, from: kubeSecretsJSON(fields: [kubeGcloudSignInField], values: [:])),
            [kubeGcloudSignInField: "1"])
        let discovery = [kubeGcloudSignInField, "gcpProjects"]
        XCTAssertTrue(kubeDiscoverNeedsSignIn(discovery))
        XCTAssertTrue(kubeFieldsComplete(discovery, values: [:]))
        XCTAssertEqual(
            try TalosJSON.decode(
                [String: String].self,
                from: kubeSecretsJSON(fields: discovery, values: ["gcpProjects": " sample-proj "])),
            [kubeGcloudSignInField: "1", "gcpProjects": "sample-proj"])
    }

    func testWorkforceLoginConfigIsJSONAndSignsInFirst() {
        XCTAssertEqual(kubeFieldInput(kubeLoginConfigField), .json)
        XCTAssertFalse(kubeFieldsComplete([kubeLoginConfigField], values: [:]))
        XCTAssertTrue(kubeFieldsComplete([kubeLoginConfigField], values: [kubeLoginConfigField: "{}"]))
        XCTAssertTrue(kubeDiscoverNeedsSignIn([kubeLoginConfigField, "gcpProjects"]))
    }

    func testGoogleDiscoverySecrets() throws {
        let empty = try TalosJSON.decode([String: String].self, from: kubeGoogleSignInSecretsJSON())
        XCTAssertEqual(empty, [kubeGoogleSignInField: "ios"])
        let projects = try TalosJSON.decode(
            [String: String].self,
            from: kubeGoogleSignInSecretsJSON(projects: "  sample-proj-a, sample-proj-b  "))
        XCTAssertEqual(projects, [kubeGoogleSignInField: "ios", "gcpProjects": "sample-proj-a, sample-proj-b"])
        XCTAssertEqual(
            try TalosJSON.decode(
                [String: String].self,
                from: kubeGoogleSignInSecretsJSON(projects: "  ")), empty)
        // The Google marker is submitted by the app, never a required text field.
        let visible = [kubeGoogleSignInField, "gcpProjects"].filter { $0 != kubeGoogleSignInField }
        XCTAssertTrue(kubeFieldsComplete(visible, values: [:]))
        XCTAssertTrue(kubeFieldsComplete(visible, values: ["gcpProjects": "sample-proj-a"]))
    }

    func testCredentialImportRouting() throws {
        for field in ["gcpUserCredentialsJson", "gcpServiceAccountJson", kubeLoginConfigField] {
            let json = "{\"kind\":\"credentials\",\"provider\":\"gke\",\"field\":\"\(field)\"}"
            XCTAssertTrue(try TalosJSON.decode(ImportTextRoute.self, from: json).isGkeCredential)
        }
        for json in [
            "{\"kind\":\"kubeconfig\"}", "{\"kind\":\"talosconfig\"}", "{\"kind\":\"unknown\"}",
            "{\"kind\":\"credentials\",\"provider\":\"gke\",\"field\":\"unknown\"}",
        ] {
            XCTAssertFalse(try TalosJSON.decode(ImportTextRoute.self, from: json).isGkeCredential)
        }
    }

    func testAWSConfigRouteOpensEksDiscovery() throws {
        let json = """
            {"kind":"credentials","provider":"eks","field":"awsSsoStartUrl","values":{"awsSsoStartUrl":"https://example.awsapps.com/start",\
            "awsSsoRegion":"us-east-1","awsAccountId":"123456789012","awsRoleName":"ReadOnly","awsRegions":"eu-west-1"}}
            """
        let route = try TalosJSON.decode(ImportTextRoute.self, from: json)
        XCTAssertTrue(route.isEksIdentityCenter)
        XCTAssertFalse(route.isGkeCredential)
        XCTAssertEqual(route.values["awsRegions"], "eu-west-1")
        XCTAssertTrue(KubeSsoRoleChoice(accountId: "123456789012", roleName: "ReadOnly").matches(route.values))
        XCTAssertFalse(KubeSsoRoleChoice(accountId: "123456789012", roleName: "Admin").matches(route.values))
        let keys = try TalosJSON.decode(
            ImportTextRoute.self, from: "{\"kind\":\"refused\",\"provider\":\"eks\",\"field\":\"awsAccessKeyId\"}")
        XCTAssertTrue(keys.isAwsAccessKeys)
        XCTAssertFalse(keys.isEksIdentityCenter)
        XCTAssertTrue(keys.values.isEmpty)
    }

    func testOmniConfigRouteOpensOmniSignIn() throws {
        let account = try TalosJSON.decode(
            ImportTextRoute.self,
            from: """
                {"kind":"credentials","provider":"omni","field":"omniEmail","values":{"omniUrl":"https://acme.omni.siderolabs.io","omniEmail":"ops@example.com"}}
                """)
        XCTAssertTrue(account.isOmni)
        XCTAssertFalse(account.isOmniServiceAccount)
        XCTAssertFalse(account.isEksIdentityCenter)
        let sa = try TalosJSON.decode(
            ImportTextRoute.self,
            from: """
                {"kind":"credentials","provider":"omni","field":"serviceAccountKey","values":{"omniUrl":"https://acme.omni.siderolabs.io"}}
                """)
        XCTAssertTrue(sa.isOmniServiceAccount)
        XCTAssertFalse(try TalosJSON.decode(ImportTextRoute.self, from: "{\"kind\":\"talosconfig\"}").isOmni)
    }

    func testSignInRequiredReason() {
        let message = "kube-sign-in-required: sign in to this cluster (eks): the session expired"
        XCTAssertEqual(kubeSignInRequiredReason(message), "sign in to this cluster (eks): the session expired")
        XCTAssertTrue(isKubeSignInRequired(message))
        XCTAssertEqual(kubeSignInRequiredReason("kube-sign-in-required"), "")
        XCTAssertNil(kubeSignInRequiredReason("Kubernetes API: timed out"))
        XCTAssertFalse(isKubeSignInRequired("forbidden"))
    }

    func testRememberedValuesPickTheirOption() throws {
        let json = """
            {"method":"eks","kind":"credentials","options":[["awsAccessKeyId","awsSecretAccessKey"],["awsSsoStartUrl","awsSsoRegion"]],
             "values":{"awsSsoStartUrl":"https://acme.awsapps.com/start","awsSsoRegion":"eu-west-1"},"signedIn":false}
            """
        let info = try XCTUnwrap(try KubeSignInInfo.decode(json))
        XCTAssertEqual(info.values["awsSsoRegion"], "eu-west-1")
        XCTAssertEqual(info.rememberedOption, 1)
        XCTAssertTrue(kubeFieldsComplete(info.fieldSets[1], values: info.values))
    }

    func testSignInInfoDecodes() throws {
        let json = """
            {"method":"eks","kind":"credentials","fields":["awsSsoStartUrl","awsSsoRegion","awsAccountId","awsRoleName"],
             "options":[["awsSsoStartUrl","awsSsoRegion","awsAccountId","awsRoleName"],["awsAccessKeyId","awsSecretAccessKey","awsSessionToken"]],
             "signedIn":true,"user":"arn:aws:iam::1:user/me","sessionExpires":1790000000}
            """
        let info = try XCTUnwrap(try KubeSignInInfo.decode(json))
        XCTAssertEqual(info.method, "eks")
        XCTAssertTrue(info.isCredentials)
        XCTAssertEqual(info.fieldSets.count, 2)
        XCTAssertTrue(info.signedIn)
        XCTAssertEqual(info.user, "arn:aws:iam::1:user/me")
        XCTAssertEqual(info.sessionExpires, 1_790_000_000)

        XCTAssertEqual(info.values, [:])
        XCTAssertEqual(info.rememberedOption, 0)

        let browser = try XCTUnwrap(try KubeSignInInfo.decode(#"{"method":"oidc","kind":"browser","signedIn":false}"#))
        XCTAssertFalse(browser.isCredentials)
        XCTAssertEqual(browser.fieldSets, [])
        XCTAssertNil(browser.user)

        let single = KubeSignInInfo(method: "gke", kind: "credentials", fields: ["gcpServiceAccountJson"])
        XCTAssertEqual(single.fieldSets, [["gcpServiceAccountJson"]])
        XCTAssertEqual(kubeFieldInput("gcpUserCredentialsJson"), .json)
        XCTAssertEqual(kubeFieldInput("gcpOAuthClientSecret"), .secret)
        XCTAssertEqual(kubeFieldInput("gcpOAuthClientId"), .plain)

        // The OAuth client of the last sign-in reopens its option, filled.
        let gke = try XCTUnwrap(
            try KubeSignInInfo.decode(
                #"""
                {"method":"gke","kind":"credentials","options":[["gcpServiceAccountJson"],["gcpUserCredentialsJson"],["gcpOAuthClientId","gcpOAuthClientSecret"]],"values":{"gcpOAuthClientId":"123-abc.apps.googleusercontent.com","gcpOAuthClientSecret":"s"},"signedIn":false}
                """#))
        XCTAssertEqual(gke.rememberedOption, 2)
        XCTAssertTrue(kubeFieldsComplete(gke.fieldSets[2], values: gke.values))

        // "Sign in with Google" (a build with a Google client) is a marker the app does not
        // render yet: it decodes, and its option is never complete from typed values.
        let native = try XCTUnwrap(
            try KubeSignInInfo.decode(
                #"""
                {"method":"gke","kind":"credentials","options":[["gcpServiceAccountJson"],["gcpGoogleSignIn"]],"signedIn":false}
                """#))
        XCTAssertEqual(native.fieldSets[1], ["gcpGoogleSignIn"])
        XCTAssertFalse(kubeFieldsComplete(native.fieldSets[1], values: [:]))
        XCTAssertTrue(kubeFieldsComplete(native.fieldSets[1], values: [kubeGoogleSignInField: "ios"]))
        XCTAssertEqual(kubeGoogleSignInSecretsJSON(), #"{"gcpGoogleSignIn":"ios"}"#)
    }

    func testIdentityCenterRoleChoices() throws {
        let info = try XCTUnwrap(
            try KubeSignInInfo.decode(
                #"""
                {"method":"eks","kind":"credentials","options":[["awsSsoStartUrl","awsSsoRegion","awsAccountId","awsRoleName"]],"values":{"awsSsoStartUrl":"https://example.awsapps.com/start","awsSsoRegion":"eu-west-1"},"signedIn":true,"choices":[{"accountId":"123456789012","accountName":"Production","roleName":"ReadOnly"},{"accountId":"210987654321","roleName":"Admin"}]}
                """#))
        XCTAssertEqual(info.choices.count, 2)
        XCTAssertEqual(info.choices[0].label, "Production · ReadOnly")
        XCTAssertEqual(info.choices[1].label, "210987654321 · Admin")
        // JSONSerialization may escape the slashes: compare what Go decodes.
        let sent =
            try JSONSerialization.jsonObject(with: Data(info.choices[0].secretsJSON(values: info.values).utf8))
            as? [String: String]
        XCTAssertEqual(
            sent,
            [
                "awsAccountId": "123456789012", "awsRoleName": "ReadOnly", "awsSsoRegion": "eu-west-1",
                "awsSsoStartUrl": "https://example.awsapps.com/start",
            ])
        // Only the start URL and region are needed: the account and role come after the sign-in.
        XCTAssertTrue(kubeFieldsComplete(info.fieldSets[0], values: info.values))
        XCTAssertFalse(
            kubeFieldsComplete(info.fieldSets[0], values: ["awsSsoStartUrl": "https://example.awsapps.com/start"]))
        XCTAssertEqual(
            try XCTUnwrap(try KubeSignInInfo.decode(#"{"method":"eks","kind":"credentials","signedIn":false}"#))
                .choices, [])
    }

    func testCallbackSchemeOfTheRedirect() {
        // Google's iOS client comes back to its reversed client ID; the session closes on it.
        XCTAssertEqual(
            kubeCallbackScheme(of: "com.googleusercontent.apps.123-abc:/oauth2redirect"),
            "com.googleusercontent.apps.123-abc")
        XCTAssertEqual(kubeCallbackScheme(of: "http://127.0.0.1:4242"), "ichor")
        XCTAssertEqual(kubeCallbackScheme(of: "https://cyrinux.github.io/ichor/auth/google/"), "ichor")
        XCTAssertEqual(kubeCallbackScheme(of: nil), "ichor")
        XCTAssertEqual(kubeCallbackScheme(of: "no scheme here"), "ichor")
        XCTAssertEqual(kubeCallbackScheme(of: "1bad:/x"), "ichor")

        XCTAssertNil(try KubeSignInInfo.decode(""))
    }

    func testPromptDecodes() throws {
        let device = try TalosJSON.decode(
            KubeSignInPrompt.self,
            from: """
                {"kind":"device","url":"https://login.example/device?code=AB","userCode":"AB-CD",
                 "verificationUrl":"https://login.example/device","expiresIn":900}
                """)
        XCTAssertTrue(device.isDevice)
        XCTAssertEqual(device.userCode, "AB-CD")
        XCTAssertEqual(device.openURL, "https://login.example/device?code=AB")
        XCTAssertEqual(device.expiresIn, 900)

        let bare = KubeSignInPrompt(kind: "device", url: "", verificationURL: "https://v.example")
        XCTAssertEqual(bare.openURL, "https://v.example")

        let browser = try TalosJSON.decode(
            KubeSignInPrompt.self,
            from: """
                {"kind":"browser","url":"https://idp.example/auth?x=1","redirectPrefix":"http://localhost:8000"}
                """)
        XCTAssertFalse(browser.isDevice)
        XCTAssertEqual(browser.redirectPrefix, "http://localhost:8000")
    }

    func testFieldInputs() {
        XCTAssertEqual(kubeFieldInput("gcpServiceAccountJson"), .json)
        XCTAssertEqual(kubeFieldInput("awsSecretAccessKey"), .secret)
        XCTAssertEqual(kubeFieldInput("rancherApiKey"), .secret)
        XCTAssertEqual(kubeFieldInput("awsAccessKeyId"), .plain)
        XCTAssertEqual(kubeFieldInput("rancherServer"), .plain)
        XCTAssertEqual(kubeFieldInput("ovhClientSecret"), .secret)
        XCTAssertEqual(kubeFieldInput("ovhClientId"), .plain)
        XCTAssertTrue(kubeFieldOptional("ovhEndpoint"))
        XCTAssertTrue(kubeFieldOptional("ovhProjects"))
        XCTAssertFalse(kubeFieldOptional("ovhClientSecret"))
        XCTAssertTrue(kubeFieldOptional("awsSessionToken"))
        XCTAssertFalse(kubeFieldOptional("awsAccessKeyId"))
    }

    func testSecretsJSONKeepsTheOptionFieldsTrimmed() throws {
        let fields = ["awsAccessKeyId", "awsSecretAccessKey", "awsSessionToken"]
        let values = [
            "awsAccessKeyId": " AKIA ", "awsSecretAccessKey": "s3cr\"et", "awsSessionToken": "  ",
            "awsSsoStartUrl": "https://other",
        ]
        let json = kubeSecretsJSON(fields: fields, values: values)
        let decoded = try JSONDecoder().decode([String: String].self, from: Data(json.utf8))
        XCTAssertEqual(decoded, ["awsAccessKeyId": "AKIA", "awsSecretAccessKey": "s3cr\"et"])
        XCTAssertEqual(kubeSecretsJSON(fields: [], values: [:]), "{}")

        XCTAssertTrue(kubeFieldsComplete(fields, values: values))
        XCTAssertFalse(kubeFieldsComplete(fields, values: ["awsAccessKeyId": "x"]))
    }

    func testDiscoverFields() throws {
        let fields = try decodeKubeDiscoverFields(
            #"{"eks":["awsRegion","awsAccessKeyId"],"gke":["gcpServiceAccountJson"]}"#)
        XCTAssertEqual(fields["eks"], ["awsRegion", "awsAccessKeyId"])
        XCTAssertEqual(kubeDiscoverProviders, ["eks", "gke", "aks", "digitalocean", "rancher", "ovh"])

        // GKE takes a service account key or gcloud user credentials; the others their one set.
        let options = try decodeKubeDiscoverOptions(
            #"{"gke":[["gcpServiceAccountJson"],["gcpUserCredentialsJson","gcpProjects"]]}"#)
        XCTAssertEqual(
            kubeDiscoverOptionSets(provider: "gke", fields: fields, options: options),
            [["gcpServiceAccountJson"], ["gcpUserCredentialsJson", "gcpProjects"]])
        XCTAssertEqual(
            kubeDiscoverOptionSets(provider: "eks", fields: fields, options: options),
            [["awsRegion", "awsAccessKeyId"]])
        XCTAssertEqual(kubeDiscoverOptionSets(provider: "aks", fields: fields, options: options), [])
        // Every option supplied by Go is offered, including both browser sign-ins.
        let withBrowser = try decodeKubeDiscoverOptions(
            #"{"gke":[["gcpServiceAccountJson"],["gcpUserCredentialsJson","gcpProjects"],"#
                + #"["gcpOAuthClientId","gcpOAuthClientSecret","gcpOAuthRedirectUrl","gcpProjects"],["gcpGoogleSignIn","gcpProjects"]]}"#
        )
        XCTAssertEqual(
            kubeDiscoverOptionSets(provider: "gke", fields: fields, options: withBrowser),
            [
                ["gcpServiceAccountJson"], ["gcpUserCredentialsJson", "gcpProjects"],
                ["gcpOAuthClientId", "gcpOAuthClientSecret", "gcpOAuthRedirectUrl", "gcpProjects"],
                [kubeGoogleSignInField, "gcpProjects"],
            ])
        // With no registered Google client, Go omits the marker; the app offers only
        // the sets supplied and never invents a Google sign-in option.
        XCTAssertFalse(
            kubeDiscoverOptionSets(provider: "gke", fields: fields, options: options)
                .contains { $0.contains(kubeGoogleSignInField) })
        XCTAssertTrue(
            kubeFieldsComplete(["gcpUserCredentialsJson", "gcpProjects"], values: ["gcpUserCredentialsJson": "{}"]))

    }

    func testDiscoveryProgress() {
        let listing = DiscoveryProgress.decode(#"{"running":true,"projects":0,"scanned":0,"clusters":0}"#)
        XCTAssertEqual(listing, DiscoveryProgress(running: true))
        XCTAssertNil(listing?.fraction)

        let reading = DiscoveryProgress.decode(#"{"running":true,"projects":200,"scanned":50,"clusters":3}"#)
        XCTAssertEqual(reading?.fraction, 0.25)
        XCTAssertEqual(reading?.clusters, 3)
        XCTAssertEqual(reading?.refused, [])
        XCTAssertNil(DiscoveryProgress.decode("not json"))

        let regions = DiscoveryProgress.decode(
            #"{"running":true,"projects":4,"scanned":4,"clusters":2,"refused":["eu-north-1"]}"#)
        XCTAssertEqual(regions?.refused, ["eu-north-1"])

        let named = DiscoveryProgress.decode(
            #"{"running":true,"projects":4,"scanned":1,"clusters":3,"current":["proj-a","proj-b"],"found":["web.europe-west1.gke"]}"#
        )
        XCTAssertEqual(named?.current, ["proj-a", "proj-b"])
        XCTAssertEqual(named?.found, ["web.europe-west1.gke"])
        XCTAssertEqual(named?.foundMore, 2)
        XCTAssertEqual(regions?.current, [])
        XCTAssertEqual(regions?.foundMore, 2)
    }

    func testSignInProgress() {
        let running = SignInProgress.decode(
            #"{"running":true,"done":2,"total":8,"current":"web.europe-west1.gke","failed":["api.europe-west1.gke"]}"#)
        XCTAssertEqual(
            running,
            SignInProgress(
                running: true, done: 2, total: 8, current: "web.europe-west1.gke", failed: ["api.europe-west1.gke"]))
        XCTAssertEqual(running?.fraction, 0.25)
        XCTAssertEqual(SignInProgress.decode(#"{"running":false,"done":0,"total":0}"#)?.fraction, 0)
        XCTAssertNil(SignInProgress.decode("not json"))

        XCTAssertEqual(
            try decodeSignInDiscovered(#"{"failed":[{"name":"api.europe-west1.gke","error":"the key was refused"}]}"#),
            ["api.europe-west1.gke: the key was refused"])
        XCTAssertEqual(try decodeSignInDiscovered(#"{"failed":[]}"#), [])
        XCTAssertThrowsError(try decodeSignInDiscovered("not json"))
    }

    func testImportedSignInContexts() {
        let summary = ConfigSummary(
            current: "a",
            contexts: [
                ContextSummary(name: "eks-a", kind: ContextKind.kube, signIn: "eks"),
                ContextSummary(name: "eks-b", kind: ContextKind.kube, signIn: "eks"),
                ContextSummary(name: "static", kind: ContextKind.kube),
                ContextSummary(name: "eks-c", kind: ContextKind.kube, signIn: "eks"),
                ContextSummary(name: "broken", kind: ContextKind.kube, problem: "kube-invalid", signIn: "eks"),
            ])
        let names = importedSignInContexts(
            summary: summary, selected: [0, 1, 2, 4], replacing: [1],
            conflicts: [(index: 0, suggested: "eks-a-1"), (index: 1, suggested: "eks-b-1")])
        XCTAssertEqual(names, ["eks-a-1", "eks-b"])
        XCTAssertTrue(isNotCredentialsMethod("this cluster does not sign in with credentials"))
        XCTAssertFalse(isNotCredentialsMethod("enter a DigitalOcean API token"))
    }

    func testAuthMap() {
        var map = KubeAuthMap.saving([:], key: "fp1", state: #"{"method":"oidc"}"#)
        map = KubeAuthMap.saving(map, key: "fp2", state: #"{"method":"gke"}"#)
        XCTAssertEqual(map.count, 2)
        map = KubeAuthMap.saving(map, key: "fp1", state: "")
        XCTAssertEqual(Array(map.keys), ["fp2"])
        XCTAssertEqual(KubeAuthMap.saving(map, key: "", state: "x"), map)

        let data = KubeAuthMap.encode(map)
        XCTAssertEqual(KubeAuthMap.decode(data), map)
        XCTAssertEqual(KubeAuthMap.decode(nil), [:])
        XCTAssertEqual(KubeAuthMap.decode(Data("not json".utf8)), [:])

        let kept = KubeAuthMap.keeping(["a": "1", "b": "2", "c": ""], fingerprints: ["a", "c", ""])
        XCTAssertEqual(kept, ["a": "1"])
    }

    func testKubeAccessRouting() {
        let talos = ContextSummary(name: "lab", fingerprint: "t1", roles: ["os:reader"])
        let kube = ContextSummary(name: "lab-oidc", kind: ContextKind.kube, fingerprint: "k1")
        let links = ["t1": "k1"]
        XCTAssertEqual(kubeAccessContext(of: talos, links: links, kubeContexts: [kube]), "lab-oidc")
        XCTAssertNil(kubeAccessContext(of: talos, links: [:], kubeContexts: [kube]))
        XCTAssertNil(kubeAccessContext(of: talos, links: ["t1": "gone"], kubeContexts: [kube]))
        XCTAssertNil(kubeAccessContext(of: kube, links: ["k1": "k1"], kubeContexts: [kube]))
        let demo = ContextSummary(name: "demo", fingerprint: "t1", demo: true)
        XCTAssertNil(kubeAccessContext(of: demo, links: links, kubeContexts: [kube]))
        // An Omni cluster's Kubernetes goes through Omni: a link set earlier does not apply.
        let omni = ContextSummary(name: "acme-demo", fingerprint: "t1", signIn: "omni", omni: true, authKey: "omnikey")
        XCTAssertNil(kubeAccessContext(of: omni, links: links, kubeContexts: [kube]))
        XCTAssertNil(kubeAccessContext(of: nil, links: links, kubeContexts: [kube]))

        XCTAssertEqual(
            keepKubeAccess(["t1": "k1", "t2": "k1", "t1x": "gone"], talos: ["t1", "t1x"], kube: ["k1"]), ["t1": "k1"])
    }

    func testLinkedTalosClusterAllowsKubernetes() {
        let reader = ContextSummary(name: "lab", fingerprint: "t1", roles: ["os:reader"])
        XCTAssertFalse(reader.allows(.workloads))
        XCTAssertTrue(reader.allows(.workloads, kubeLinked: true))
        XCTAssertFalse(reader.allows(.kubeconfig, kubeLinked: true))
        XCTAssertFalse(reader.allows(.upgrade, kubeLinked: true))
        XCTAssertFalse(reader.allows(.workloads, kubeLinked: false))
    }

    func testContextSummaryDecodesSignIn() throws {
        let json = #"{"name":"a","kind":"kube","fingerprint":"f","auth":"oidc","signIn":"oidc"}"#
        let ctx = try TalosJSON.decode(ContextSummary.self, from: json)
        XCTAssertEqual(ctx.signIn, "oidc")
        let plain = try TalosJSON.decode(ContextSummary.self, from: #"{"name":"b","signIn":""}"#)
        XCTAssertNil(plain.signIn)
    }

    func testBackupCarriesKubeAuthAndAccess() throws {
        let json = """
            {"format":2,"platform":"android","talosconfig":"context: lab\\n","kubeconfig":"kind: Config\\n",
             "clusters":{"t1":{"kubeAccess":"k1"},"t2":{"kubeAccess":"gone"},"k1":{"name":"OIDC"}},
             "kubeAuth":{"k1":"{\\"method\\":\\"gke\\"}","gone":"{}","k2":""}}
            """
        let payload = try JSONDecoder().decode(BackupPayload.self, from: Data(json.utf8))
        XCTAssertEqual(payload.kubeAuth?["k1"], #"{"method":"gke"}"#)
        XCTAssertEqual(restoredKubeAuth(payload, fingerprints: ["t1", "t2", "k1", "k2"]), ["k1": #"{"method":"gke"}"#])
        let restored = restoredClusters(payload.clusters, fingerprints: ["t1", "t2", "k1"])
        XCTAssertEqual(restored.kubeAccess, ["t1": "k1"])

        let clusters = backupClusters(
            fingerprints: ["t1", "k1"], names: [:], colors: [:], kubeServers: [:],
            kubeAccess: ["t1": "k1", "gone": "k1"])
        XCTAssertEqual(clusters["t1"]?.kubeAccess, "k1")
        XCTAssertNil(clusters["k1"]?.kubeAccess)
        XCTAssertNil(clusters["gone"])

        // Older payloads have neither.
        let old = try JSONDecoder().decode(BackupPayload.self, from: Data(#"{"format":1,"talosconfig":"x"}"#.utf8))
        XCTAssertNil(old.kubeAuth)
        XCTAssertEqual(restoredKubeAuth(old, fingerprints: ["k1"]), [:])

        // Written only when set.
        var out = BackupPayload(talosconfig: "x")
        XCTAssertFalse(try TalosJSON.encode(out).contains("kubeAuth"))
        out.kubeAuth = ["k1": "{}"]
        XCTAssertTrue(try TalosJSON.encode(out).contains("\"kubeAuth\""))
    }

    func testAuthStoreKeepsKubeAndOmniFingerprints() {
        let talos = [
            ContextSummary(name: "lab", fingerprint: "t1", roles: ["os:admin"]),
            ContextSummary(name: "prod", fingerprint: "t2", signIn: "omni", omni: true, identity: "ops@example.com"),
        ]
        let kube = [ContextSummary(name: "eks", kind: ContextKind.kube, fingerprint: "k1", auth: "eks")]
        XCTAssertEqual(authStoreFingerprints(talos: talos, kube: kube), ["k1", "t2"])
        XCTAssertEqual(authStoreFingerprints(talos: talos, kube: []), ["t2"])
        XCTAssertEqual(authStoreFingerprints(talos: [], kube: []), [])
    }

    func testAuthStoreKeepsKubeAndTalosBastions() {
        let kube = [ContextSummary(name: "prod", kind: ContextKind.kube, fingerprint: "k1", bastionKey: "bastionk")]
        let talos = [ContextSummary(name: "lab", fingerprint: "t1", bastionKey: "bastiont")]
        XCTAssertEqual(authStoreFingerprints(talos: talos, kube: kube), ["k1", "bastionk", "bastiont"])
        XCTAssertEqual(authStoreFingerprints(talos: [ContextSummary(name: "lab", fingerprint: "t1")], kube: []), [])
    }
}
