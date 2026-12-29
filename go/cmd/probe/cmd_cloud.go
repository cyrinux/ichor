package main

import (
	"encoding/json"
	"errors"
	"flag"
	"fmt"
	"os"
	"strconv"
	"strings"

	"github.com/cyrinux/ichor/go/ichorgo"
)

// The token comes from HETZNER_TOKEN, the OVHcloud service account from OVH_ENDPOINT, OVH_CLIENT_ID,
// OVH_CLIENT_SECRET and OVH_PROJECT, the AWS keys from AWS_ACCESS_KEY_ID, AWS_SECRET_ACCESS_KEY,
// AWS_SESSION_TOKEN and AWS_REGION, the Azure service principal from AZURE_TENANT_ID,
// AZURE_CLIENT_ID, AZURE_CLIENT_SECRET, AZURE_SUBSCRIPTION_ID and AZURE_LOCATION, the Google
// service account key from GOOGLE_APPLICATION_CREDENTIALS (the key file's path) or
// GCP_SERVICE_ACCOUNT_JSON, with GCP_PROJECT and GCP_ZONE (never a flag: it would show in the
// shell history). The Scaleway key comes from SCW_ACCESS_KEY, SCW_SECRET_KEY,
// SCW_DEFAULT_PROJECT_ID and SCW_DEFAULT_ZONE, the names Scaleway's own CLI reads.
var cloudCommands = []command{
	{name: "hetzner", args: "test|options|estimate ARCH LOCATION|snapshot ARCH LOCATION -yes|create TEMPLATE ROLE HOSTNAME DISK TYPE LOCATION SNAPSHOT_ID -yes|new-cluster NAME TYPE LOCATION SNAPSHOT_ID -yes|cluster-estimate TYPE LOCATION", run: func(e env) (string, error) {
		token := os.Getenv("HETZNER_TOKEN")
		if token == "" && flag.Arg(1) != "options" {
			return "", errors.New("set HETZNER_TOKEN to a scratch project's token")
		}

		tokenJSON, err := json.Marshal(map[string]string{"token": token})
		if err != nil {
			return "", err
		}

		switch flag.Arg(1) {
		case "test":
			return ichorgo.HetznerTest(string(tokenJSON))
		case "options":
			return ichorgo.HetznerOptions(e.cfg, e.context, string(tokenJSON))
		case "create":
			return hetznerCreate(e, string(tokenJSON))
		case "estimate":
			return ichorgo.HetznerSnapshotEstimate(string(tokenJSON), flag.Arg(2), flag.Arg(3))
		case "snapshot":
			return hetznerSnapshot(e, string(tokenJSON))
		case "new-cluster":
			return hetznerNewCluster(e, string(tokenJSON))
		case "cluster-estimate":
			return ichorgo.HetznerNewClusterEstimate(e.cfg, e.context, string(tokenJSON), flag.Arg(2), flag.Arg(3))
		}

		return "", errors.New("usage: hetzner test|options|estimate|snapshot|create|new-cluster|cluster-estimate …")
	}},
	{name: "ovh", args: "test|options|policy|image-estimate REGION|image TEMPLATE REGION [FLAVOR_ID] -yes|create TEMPLATE ROLE HOSTNAME DISK REGION FLAVOR_ID IMAGE_ID -yes", run: func(e env) (string, error) {
		credJSON, err := json.Marshal(map[string]string{
			"endpoint": os.Getenv("OVH_ENDPOINT"), "clientId": os.Getenv("OVH_CLIENT_ID"),
			"clientSecret": os.Getenv("OVH_CLIENT_SECRET"), "project": os.Getenv("OVH_PROJECT"),
		})
		if err != nil {
			return "", err
		}

		switch flag.Arg(1) {
		case "test":
			return ichorgo.OVHTest(string(credJSON))
		case "options":
			return ichorgo.OVHOptions(e.cfg, e.context, string(credJSON))
		case "policy":
			return ichorgo.OVHServiceAccountPolicy(os.Getenv("OVH_PROJECT")), nil
		case "image-estimate":
			return ichorgo.OVHImageEstimate(e.cfg, e.context, string(credJSON), flag.Arg(2))
		case "image":
			return ovhImage(e, string(credJSON))
		case "create":
			return ovhCreate(e, string(credJSON))
		}

		return "", errors.New("usage: ovh test|options|policy|image-estimate|image|create …")
	}},
	{name: "scaleway", args: "test|options|policy|image-estimate ARCH [ZONE]|image TEMPLATE [ARCH] [ZONE] -yes|create TEMPLATE ROLE HOSTNAME DISK ZONE TYPE IMAGE_ID -yes|network ROLE ZONE [-omni] -yes", run: func(e env) (string, error) {
		credJSON, err := json.Marshal(map[string]string{
			"accessKey": os.Getenv("SCW_ACCESS_KEY"), "secretKey": os.Getenv("SCW_SECRET_KEY"),
			"project": os.Getenv("SCW_DEFAULT_PROJECT_ID"), "zone": os.Getenv("SCW_DEFAULT_ZONE"),
		})
		if err != nil {
			return "", err
		}

		switch flag.Arg(1) {
		case "test":
			return ichorgo.ScalewayTest(string(credJSON))
		case "options":
			return ichorgo.ScalewayOptions(e.cfg, e.context, string(credJSON))
		case "policy":
			return ichorgo.ScalewayPolicy(os.Getenv("SCW_DEFAULT_PROJECT_ID")), nil
		case "image-estimate":
			return ichorgo.ScalewayImageEstimate(string(credJSON), flag.Arg(2), flag.Arg(3))
		case "image":
			return scalewayImage(e, string(credJSON))
		case "create":
			return scalewayCreate(e, string(credJSON))
		case "network":
			return scalewayNetwork(e, string(credJSON))
		}

		return "", errors.New("usage: scaleway test|options|policy|create …")
	}},
	{name: "aws", args: "test|options|policy|price TYPE|estimate ARCH REGION|image TEMPLATE ARCH SUBNET SG|- -yes|create TEMPLATE ROLE HOSTNAME DISK TYPE AMI SUBNET SG[,SG] -yes|" +
		"signin START_URL SSO_REGION [ACCOUNT ROLE]|network ROLE [-omni] -yes", run: func(e env) (string, error) {
		credJSON, err := json.Marshal(map[string]string{
			"accessKeyId": os.Getenv("AWS_ACCESS_KEY_ID"), "secretAccessKey": os.Getenv("AWS_SECRET_ACCESS_KEY"),
			"sessionToken": os.Getenv("AWS_SESSION_TOKEN"), "region": os.Getenv("AWS_REGION"),
		})
		if err != nil {
			return "", err
		}

		switch flag.Arg(1) {
		case "test":
			return ichorgo.AWSTest(string(credJSON))
		case "options":
			return ichorgo.AWSOptions(e.cfg, e.context, string(credJSON))
		case "policy":
			return ichorgo.AWSIAMPolicy(), nil
		case "price":
			return ichorgo.AWSPrice(string(credJSON), flag.Arg(2))
		case "estimate":
			return ichorgo.AWSImageEstimate(string(credJSON), flag.Arg(2), flag.Arg(3))
		case "image":
			return awsImage(e, string(credJSON))
		case "create":
			return awsCreate(e, string(credJSON))
		case "signin":
			return awsSignIn()
		case "network":
			return awsNetwork(e, string(credJSON))
		}

		return "", errors.New("usage: aws test|options|policy|price TYPE|estimate|image|create|signin|network …")
	}},
	{name: "azure", args: "test|options|role [RG]|price LOCATION SIZE|estimate ARCH LOCATION|image TEMPLATE ARCH RG LOCATION SUBNET_ID NSG_ID|- -yes|" +
		"create TEMPLATE ROLE HOSTNAME DISK RG LOCATION SIZE IMAGE_ID SUBNET_ID NSG_ID|- -yes|signin [TENANT [SUBSCRIPTION_ID]]|network RG LOCATION [-omni] -yes", run: func(e env) (string, error) {
		if flag.Arg(1) == "signin" {
			return azureSignIn()
		}

		credJSON, err := json.Marshal(map[string]string{
			"tenantId": os.Getenv("AZURE_TENANT_ID"), "clientId": os.Getenv("AZURE_CLIENT_ID"), "clientSecret": os.Getenv("AZURE_CLIENT_SECRET"),
			"subscriptionId": os.Getenv("AZURE_SUBSCRIPTION_ID"), "location": os.Getenv("AZURE_LOCATION"),
		})
		if err != nil {
			return "", err
		}

		switch flag.Arg(1) {
		case "test":
			return ichorgo.AzureTest(string(credJSON))
		case "options":
			return ichorgo.AzureOptions(e.cfg, e.context, string(credJSON))
		case "role":
			return ichorgo.AzureRoleDefinition(os.Getenv("AZURE_SUBSCRIPTION_ID"), flag.Arg(2)), nil
		case "price":
			return ichorgo.AzurePrice(string(credJSON), flag.Arg(2), flag.Arg(3))
		case "estimate":
			return ichorgo.AzureImageEstimate(string(credJSON), flag.Arg(2), flag.Arg(3))
		case "image":
			return azureImage(e, string(credJSON))
		case "create":
			return azureCreate(e, string(credJSON))
		case "network":
			return azureNetwork(e, string(credJSON))
		}

		return "", errors.New("usage: azure test|options|role [RG]|price LOCATION SIZE|estimate|image|create|signin|network …")
	}},
	{name: "gcp", args: "test|options|role|price ZONE TYPE|estimate ARCH ZONE|image TEMPLATE ARCH ZONE SUBNET -yes|" +
		"create TEMPLATE ROLE HOSTNAME DISK PROJECT ZONE TYPE IMAGE SUBNET -yes|signin gcloud|oauth|workforce [SECRETS_JSON]|" +
		"network ROLE [-omni] -yes", run: func(e env) (string, error) {
		switch flag.Arg(1) {
		case "role":
			return ichorgo.GCPRoleDefinition(os.Getenv("GCP_PROJECT")), nil
		case "signin":
			return gcpSignIn()
		}

		credJSON, err := gcpCredential()
		if err != nil {
			return "", err
		}

		switch flag.Arg(1) {
		case "test":
			return ichorgo.GCPTest(credJSON)
		case "options":
			return ichorgo.GCPOptions(e.cfg, e.context, credJSON)
		case "price":
			return ichorgo.GCPPrice(credJSON, flag.Arg(2), flag.Arg(3))
		case "estimate":
			return ichorgo.GCPImageEstimate(credJSON, flag.Arg(2), flag.Arg(3))
		case "image":
			return gcpImage(e, credJSON)
		case "create":
			return gcpCreate(e, credJSON)
		case "network":
			return gcpNetwork(e, credJSON)
		}

		return "", errors.New("usage: gcp test|options|role|price ZONE TYPE|estimate|image|create|signin|network …")
	}},
}

// gcpSignIn runs a Google sign-in for the create in the browser and prints the credential JSON
// once, on stdout (it holds a refresh token: keep it out of logs), with the account's projects
// on stderr. GCP_USER_CREDENTIALS_JSON=<that JSON> GCP_PROJECT=<one of them> then drives the
// other commands.
func gcpSignIn() (string, error) {
	listener := &probeSignInListener{done: make(chan string, 1)}
	ichorgo.GCPSignInStart(flag.Arg(2), flag.Arg(3), listener)

	if msg := <-listener.done; msg != "" {
		return "", errors.New(msg)
	}

	var result struct {
		Credential string          `json:"credential"`
		Account    string          `json:"account"`
		Projects   json.RawMessage `json:"projects"`
	}

	if err := probeJSON(ichorgo.GCPSignInCredential())(&result); err != nil {
		return "", err
	}

	fmt.Fprintln(os.Stderr, "signed in as", result.Account, "projects:", string(result.Projects))

	return result.Credential, nil
}

// gcpCredential is the GCP credential JSON: GCP_USER_CREDENTIALS_JSON (gcp signin's output) with
// GCP_PROJECT, else the key file GOOGLE_APPLICATION_CREDENTIALS names, else
// GCP_SERVICE_ACCOUNT_JSON's text.
func gcpCredential() (string, error) {
	if signed := os.Getenv("GCP_USER_CREDENTIALS_JSON"); signed != "" {
		var cred map[string]any
		if err := json.Unmarshal([]byte(signed), &cred); err != nil {
			return "", errors.New("GCP_USER_CREDENTIALS_JSON is not gcp signin's output")
		}

		cred["project"], cred["zone"] = os.Getenv("GCP_PROJECT"), os.Getenv("GCP_ZONE")
		out, err := json.Marshal(cred)

		return string(out), err
	}

	key := os.Getenv("GCP_SERVICE_ACCOUNT_JSON")

	if path := os.Getenv("GOOGLE_APPLICATION_CREDENTIALS"); path != "" {
		data, err := os.ReadFile(path) //nolint:gosec // the person's own key file
		if err != nil {
			return "", errors.New("GOOGLE_APPLICATION_CREDENTIALS names no readable key file")
		}

		key = string(data)
	}

	if key == "" {
		return "", errors.New("set GOOGLE_APPLICATION_CREDENTIALS to a scratch project's service account key file")
	}

	credJSON, err := json.Marshal(map[string]string{"serviceAccountJson": key, "project": os.Getenv("GCP_PROJECT"), "zone": os.Getenv("GCP_ZONE")})

	return string(credJSON), err
}

// gcpCreate creates a billable VM (with its boot disk and an external address): scratch
// projects only, and only with -yes.
func gcpCreate(e env, credJSON string) (string, error) {
	if flag.NArg() != 12 || flag.Arg(11) != "-yes" {
		return "", errors.New("usage: gcp create TEMPLATE ROLE HOSTNAME DISK PROJECT ZONE TYPE IMAGE SUBNET -yes (creates a billable VM)")
	}

	spec, err := json.Marshal(map[string]any{
		"templateNode": flag.Arg(2), "role": flag.Arg(3), "hostname": flag.Arg(4), "installDisk": flag.Arg(5), "labelsJson": e.labels,
		"project": flag.Arg(6), "zone": flag.Arg(7), "machineType": flag.Arg(8), "image": flag.Arg(9),
		"subnetwork": flag.Arg(10), "associatePublicIp": true,
	})
	if err != nil {
		return "", err
	}

	j := joinProbe{done: make(chan string, 1)}
	ichorgo.StartGCPCreate(e.cfg, e.context, credJSON, string(spec), j)

	return "done: " + <-j.done, nil
}

// gcpImage makes a billable image with a throwaway helper VM (with a public address): scratch
// projects only, and only with -yes.
func gcpImage(e env, credJSON string) (string, error) {
	if flag.NArg() != 7 || flag.Arg(6) != "-yes" {
		return "", errors.New("usage: gcp image TEMPLATE ARCH ZONE SUBNET -yes (runs a billable VM and keeps an image)")
	}

	spec, err := json.Marshal(map[string]any{
		"templateNode": flag.Arg(2), "arch": flag.Arg(3), "zone": flag.Arg(4), "subnetwork": flag.Arg(5), "associatePublicIp": true,
	})
	if err != nil {
		return "", err
	}

	j := joinProbe{done: make(chan string, 1)}
	ichorgo.StartGCPImage(e.cfg, e.context, credJSON, string(spec), j)

	return "done: " + <-j.done, nil
}

// azureCreate creates a billable VM (with a NIC and a public address): scratch subscriptions
// only, and only with -yes. NSG_ID "-" for none.
func azureCreate(e env, credJSON string) (string, error) {
	if flag.NArg() != 13 || flag.Arg(12) != "-yes" {
		return "", errors.New("usage: azure create TEMPLATE ROLE HOSTNAME DISK RG LOCATION SIZE IMAGE_ID SUBNET_ID NSG_ID|- -yes (creates a billable VM)")
	}

	nsg := flag.Arg(11)
	if nsg == "-" {
		nsg = ""
	}

	spec, err := json.Marshal(map[string]any{
		"templateNode": flag.Arg(2), "role": flag.Arg(3), "hostname": flag.Arg(4), "installDisk": flag.Arg(5), "labelsJson": e.labels,
		"resourceGroup": flag.Arg(6), "location": flag.Arg(7), "size": flag.Arg(8), "imageId": flag.Arg(9),
		"subnetId": flag.Arg(10), "securityGroupId": nsg, "associatePublicIp": true,
	})
	if err != nil {
		return "", err
	}

	j := joinProbe{done: make(chan string, 1)}
	ichorgo.StartAzureCreate(e.cfg, e.context, credJSON, string(spec), j)

	return "done: " + <-j.done, nil
}

// azureImage makes a billable managed image with a throwaway helper VM: scratch subscriptions
// only, and only with -yes. NSG_ID "-" for none.
func azureImage(e env, credJSON string) (string, error) {
	if flag.NArg() != 9 || flag.Arg(8) != "-yes" {
		return "", errors.New("usage: azure image TEMPLATE ARCH RG LOCATION SUBNET_ID NSG_ID|- -yes (runs a billable VM and keeps a managed image)")
	}

	nsg := flag.Arg(7)
	if nsg == "-" {
		nsg = ""
	}

	spec, err := json.Marshal(map[string]string{
		"templateNode": flag.Arg(2), "arch": flag.Arg(3), "resourceGroup": flag.Arg(4), "location": flag.Arg(5),
		"subnetId": flag.Arg(6), "securityGroupId": nsg,
	})
	if err != nil {
		return "", err
	}

	j := joinProbe{done: make(chan string, 1)}
	ichorgo.StartAzureImage(e.cfg, e.context, credJSON, string(spec), j)

	return "done: " + <-j.done, nil
}

// awsCreate runs a billable instance: scratch accounts only, and only with -yes.
func awsCreate(e env, credJSON string) (string, error) {
	if flag.NArg() != 11 || flag.Arg(10) != "-yes" {
		return "", errors.New("usage: aws create TEMPLATE ROLE HOSTNAME DISK TYPE AMI SUBNET SG[,SG] -yes (runs a billable instance)")
	}

	spec, err := json.Marshal(map[string]any{
		"templateNode": flag.Arg(2), "role": flag.Arg(3), "hostname": flag.Arg(4), "installDisk": flag.Arg(5), "labelsJson": e.labels,
		"instanceType": flag.Arg(6), "imageId": flag.Arg(7), "subnetId": flag.Arg(8),
		"securityGroupIds": strings.Split(flag.Arg(9), ","), "region": os.Getenv("AWS_REGION"),
	})
	if err != nil {
		return "", err
	}

	j := joinProbe{done: make(chan string, 1)}
	ichorgo.StartAWSCreate(e.cfg, e.context, credJSON, string(spec), j)

	return "done: " + <-j.done, nil
}

// awsNetwork makes (or reuses) the ichor-nodes security group in the default VPC and opens TCP
// 50000 to this machine's address unless -omni: it changes the account, so scratch accounts only,
// and only with -yes.
func awsNetwork(e env, credJSON string) (string, error) {
	omni := flag.NArg() == 5 && flag.Arg(3) == "-omni"
	if flag.Arg(flag.NArg()-1) != "-yes" || (flag.NArg() != 4 && !omni) {
		return "", errors.New("usage: aws network ROLE [-omni] -yes (creates a security group and adds rules to it)")
	}

	spec, err := json.Marshal(map[string]any{"role": flag.Arg(2), "omni": omni, "region": os.Getenv("AWS_REGION")})
	if err != nil {
		return "", err
	}

	return ichorgo.AWSNetworkPrepare(e.cfg, e.context, credJSON, string(spec))
}

// azureNetwork makes (or reuses) the ichor-nodes security group and virtual network: it writes at
// Azure (nothing billable), so only with -yes.
func azureNetwork(e env, credJSON string) (string, error) {
	omni := flag.NArg() == 6 && flag.Arg(4) == "-omni"
	if flag.Arg(flag.NArg()-1) != "-yes" || (flag.NArg() != 5 && !omni) {
		return "", errors.New("usage: azure network RG LOCATION [-omni] -yes (creates a security group and a virtual network)")
	}

	spec, err := json.Marshal(map[string]any{"resourceGroup": flag.Arg(2), "location": flag.Arg(3), "omni": omni})
	if err != nil {
		return "", err
	}

	return ichorgo.AzureNetworkPrepare(e.cfg, e.context, credJSON, string(spec))
}

// gcpNetwork adds the firewall rules ichor-nodes-internal and, unless -omni, ichor-phone-50000
// (TCP 50000 from this machine's address) to GCP_PROJECT's default network, for GCP_ZONE's
// region: it changes the project, so scratch projects only, never in CI, and only with -yes.
func gcpNetwork(e env, credJSON string) (string, error) {
	omni := flag.NArg() == 5 && flag.Arg(3) == "-omni"
	if flag.Arg(flag.NArg()-1) != "-yes" || (flag.NArg() != 4 && !omni) {
		return "", errors.New("usage: gcp network ROLE [-omni] -yes (adds firewall rules to the default network)")
	}

	spec, err := json.Marshal(map[string]any{"role": flag.Arg(2), "omni": omni, "project": os.Getenv("GCP_PROJECT"), "zone": os.Getenv("GCP_ZONE")})
	if err != nil {
		return "", err
	}

	return ichorgo.GCPNetworkPrepare(e.cfg, e.context, credJSON, string(spec))
}

// awsImage makes a billable AMI with a throwaway helper instance: scratch accounts only, and only
// with -yes. SG "-" for the VPC's default group.
func awsImage(e env, credJSON string) (string, error) {
	if flag.NArg() != 7 || flag.Arg(6) != "-yes" {
		return "", errors.New("usage: aws image TEMPLATE ARCH SUBNET SG|- -yes (runs a billable instance and keeps a snapshot and an AMI)")
	}

	group := flag.Arg(5)
	if group == "-" {
		group = ""
	}

	spec, err := json.Marshal(map[string]string{
		"templateNode": flag.Arg(2), "arch": flag.Arg(3), "subnetId": flag.Arg(4), "securityGroupId": group, "region": os.Getenv("AWS_REGION"),
	})
	if err != nil {
		return "", err
	}

	j := joinProbe{done: make(chan string, 1)}
	ichorgo.StartAWSImage(e.cfg, e.context, credJSON, string(spec), j)

	return "done: " + <-j.done, nil
}

// awsSignIn runs the IAM Identity Center sign-in of the EC2 create: the code and link, the wait
// for the browser, the accounts and roles; with ACCOUNT ROLE, whose the role's credentials are.
// The credential JSON (tokens and keys) is never printed.
func awsSignIn() (string, error) {
	if flag.NArg() != 4 && flag.NArg() != 6 {
		return "", errors.New("usage: aws signin START_URL SSO_REGION [ACCOUNT ROLE]")
	}

	cred, err := json.Marshal(map[string]string{"ssoStartUrl": flag.Arg(2), "ssoRegion": flag.Arg(3), "region": os.Getenv("AWS_REGION")})
	if err != nil {
		return "", err
	}

	var start struct {
		VerificationURIComplete string `json:"verificationUriComplete"`
		UserCode                string `json:"userCode"`
		Credential              string `json:"credential"`
	}

	if err := probeJSON(ichorgo.AWSSignInStart(string(cred)))(&start); err != nil {
		return "", err
	}

	fmt.Fprintf(os.Stderr, "open %s and confirm the code %s\n", start.VerificationURIComplete, start.UserCode)

	var finish struct {
		Credential string          `json:"credential"`
		Roles      json.RawMessage `json:"roles"`
	}

	if err := probeJSON(ichorgo.AWSSignInFinish(start.Credential))(&finish); err != nil {
		return "", err
	}

	if flag.NArg() == 4 {
		return string(finish.Roles), nil
	}

	var chosen struct {
		Account string `json:"account"`
		Arn     string `json:"arn"`
	}

	if err := probeJSON(ichorgo.AWSSignInChoose(finish.Credential, flag.Arg(4), flag.Arg(5)))(&chosen); err != nil {
		return "", err
	}

	return "signed in as " + chosen.Arn + " (account " + chosen.Account + ")", nil
}

// azureSignIn runs the Microsoft-account sign-in of the VM create: the code and link, the wait
// for the browser, the subscriptions; with SUBSCRIPTION_ID, the credential bound to it is tested.
// The credential JSON (the refresh token) is never printed, and nothing is written.
func azureSignIn() (string, error) {
	if flag.NArg() > 4 {
		return "", errors.New("usage: azure signin [TENANT [SUBSCRIPTION_ID]]")
	}

	cred, err := json.Marshal(map[string]string{"tenantId": flag.Arg(2), "clientId": os.Getenv("AZURE_CLIENT_ID")})
	if err != nil {
		return "", err
	}

	var start struct {
		VerificationURI string `json:"verificationUri"`
		UserCode        string `json:"userCode"`
		Credential      string `json:"credential"`
	}

	if err := probeJSON(ichorgo.AzureSignInStart(string(cred)))(&start); err != nil {
		return "", err
	}

	fmt.Fprintf(os.Stderr, "open %s and enter the code %s\n", start.VerificationURI, start.UserCode)

	var finish struct {
		Credential    string          `json:"credential"`
		Account       string          `json:"account"`
		Subscriptions json.RawMessage `json:"subscriptions"`
	}

	if err := probeJSON(ichorgo.AzureSignInFinish(start.Credential))(&finish); err != nil {
		return "", err
	}

	if flag.Arg(3) == "" {
		return "signed in as " + finish.Account + ": " + string(finish.Subscriptions), nil
	}

	var chosen struct {
		Credential string `json:"credential"`
	}

	if err := probeJSON(ichorgo.AzureSignInChoose(finish.Credential, flag.Arg(3)))(&chosen); err != nil {
		return "", err
	}

	var test map[string]any
	if err := probeJSON(ichorgo.AzureTest(chosen.Credential))(&test); err != nil {
		return "", err
	}

	delete(test, "credential")

	out, err := json.Marshal(test)

	return string(out), err
}

// probeJSON decodes a facade result, or passes its error on.
func probeJSON(out string, err error) func(any) error {
	return func(v any) error {
		if err != nil {
			return err
		}

		return json.Unmarshal([]byte(out), v)
	}
}

// ovhCreate creates a billable instance: scratch projects only, and only with -yes.
func ovhCreate(e env, credJSON string) (string, error) {
	if flag.NArg() != 10 || flag.Arg(9) != "-yes" {
		return "", errors.New("usage: ovh create TEMPLATE ROLE HOSTNAME DISK REGION FLAVOR_ID IMAGE_ID -yes (creates a billable instance)")
	}

	spec, err := json.Marshal(map[string]string{
		"templateNode": flag.Arg(2), "role": flag.Arg(3), "hostname": flag.Arg(4), "installDisk": flag.Arg(5), "labelsJson": e.labels,
		"region": flag.Arg(6), "flavorId": flag.Arg(7), "imageId": flag.Arg(8),
	})
	if err != nil {
		return "", err
	}

	j := joinProbe{done: make(chan string, 1)}
	ichorgo.StartOVHCreate(e.cfg, e.context, credJSON, string(spec), j)

	return "done: " + <-j.done, nil
}

// ovhImage makes a billable Talos snapshot with a throwaway instance in rescue mode: scratch
// projects only, and only with -yes as the last argument. FLAVOR_ID may be left out.
func ovhImage(e env, credJSON string) (string, error) {
	n := flag.NArg()
	if n < 5 || n > 6 || flag.Arg(n-1) != "-yes" {
		return "", errors.New("usage: ovh image TEMPLATE REGION [FLAVOR_ID] -yes (creates a billable instance and keeps a snapshot)")
	}

	flavor := ""
	if n == 6 {
		flavor = flag.Arg(4)
	}

	spec, err := json.Marshal(map[string]string{"templateNode": flag.Arg(2), "region": flag.Arg(3), "flavorId": flavor})
	if err != nil {
		return "", err
	}

	j := joinProbe{done: make(chan string, 1)}
	ichorgo.StartOVHImage(e.cfg, e.context, credJSON, string(spec), j)

	return "done: " + <-j.done, nil
}

// scalewayImage makes a billable Talos image with a throwaway helper Instance: scratch projects
// only, and only with -yes as the last argument. ARCH and ZONE may be left out.
func scalewayImage(e env, credJSON string) (string, error) {
	n := flag.NArg()
	if n < 4 || n > 6 || flag.Arg(n-1) != "-yes" {
		return "", errors.New("usage: scaleway image TEMPLATE [ARCH] [ZONE] -yes (runs a billable Instance and keeps a snapshot and an image)")
	}

	arch, zone := "", ""
	if n >= 5 {
		arch = flag.Arg(3)
	}

	if n == 6 {
		zone = flag.Arg(4)
	}

	spec, err := json.Marshal(map[string]string{"templateNode": flag.Arg(2), "arch": arch, "zone": zone})
	if err != nil {
		return "", err
	}

	j := joinProbe{done: make(chan string, 1)}
	ichorgo.StartScalewayImage(e.cfg, e.context, credJSON, string(spec), j)

	return "done: " + <-j.done, nil
}

// scalewayNetwork makes (or reuses) the ichor-nodes security group in ZONE and lets in the
// cluster's members and, unless -omni, this machine on TCP 50000: it changes the project
// (nothing billable), so scratch projects only, never in CI, and only with -yes.
func scalewayNetwork(e env, credJSON string) (string, error) {
	omni := flag.NArg() == 6 && flag.Arg(4) == "-omni"
	if flag.Arg(flag.NArg()-1) != "-yes" || (flag.NArg() != 5 && !omni) {
		return "", errors.New("usage: scaleway network ROLE ZONE [-omni] -yes (creates a security group and adds rules to it)")
	}

	spec, err := json.Marshal(map[string]any{"role": flag.Arg(2), "zone": flag.Arg(3), "omni": omni})
	if err != nil {
		return "", err
	}

	return ichorgo.ScalewayNetworkPrepare(e.cfg, e.context, credJSON, string(spec))
}

// scalewayCreate creates a billable Instance: scratch projects only, and only with -yes.
func scalewayCreate(e env, credJSON string) (string, error) {
	if flag.NArg() != 10 || flag.Arg(9) != "-yes" {
		return "", errors.New("usage: scaleway create TEMPLATE ROLE HOSTNAME DISK ZONE TYPE IMAGE_ID -yes (creates a billable Instance, a flexible IP and a volume)")
	}

	spec, err := json.Marshal(map[string]string{
		"templateNode": flag.Arg(2), "role": flag.Arg(3), "hostname": flag.Arg(4), "installDisk": flag.Arg(5), "labelsJson": e.labels,
		"zone": flag.Arg(6), "type": flag.Arg(7), "imageId": flag.Arg(8),
	})
	if err != nil {
		return "", err
	}

	j := joinProbe{done: make(chan string, 1)}
	ichorgo.StartScalewayCreate(e.cfg, e.context, credJSON, string(spec), j)

	return "done: " + <-j.done, nil
}

// hetznerSnapshot makes a billable snapshot with a throwaway server: scratch projects only, and
// only with -yes.
func hetznerSnapshot(e env, tokenJSON string) (string, error) {
	if flag.NArg() != 5 || flag.Arg(4) != "-yes" {
		return "", errors.New("usage: hetzner snapshot ARCH LOCATION -yes (creates a billable server and a snapshot)")
	}

	spec, err := json.Marshal(map[string]string{"arch": flag.Arg(2), "location": flag.Arg(3)})
	if err != nil {
		return "", err
	}

	j := joinProbe{done: make(chan string, 1)}
	ichorgo.StartHetznerSnapshot(e.cfg, e.context, tokenJSON, string(spec), j)

	return "done: " + <-j.done, nil
}

// hetznerCreate creates a billable server: scratch projects only, and only with -yes.
func hetznerCreate(e env, tokenJSON string) (string, error) {
	if flag.NArg() != 10 || flag.Arg(9) != "-yes" {
		return "", errors.New("usage: hetzner create TEMPLATE ROLE HOSTNAME DISK TYPE LOCATION SNAPSHOT_ID -yes (creates a billable server)")
	}

	snapshot, err := strconv.ParseInt(flag.Arg(8), 10, 64)
	if err != nil {
		return "", errors.New("SNAPSHOT_ID is a number")
	}

	spec, err := json.Marshal(map[string]any{
		"templateNode": flag.Arg(2), "role": flag.Arg(3), "hostname": flag.Arg(4), "installDisk": flag.Arg(5), "labelsJson": e.labels,
		"serverType": flag.Arg(6), "location": flag.Arg(7), "snapshotId": snapshot,
	})
	if err != nil {
		return "", err
	}

	j := joinProbe{done: make(chan string, 1)}
	ichorgo.StartHetznerCreate(e.cfg, e.context, tokenJSON, string(spec), j)

	return "done: " + <-j.done, nil
}
