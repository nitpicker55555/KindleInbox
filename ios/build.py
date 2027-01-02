#!/usr/bin/env python3
"""Build two share-sheet templates with Apple's Shortcuts CLI on macOS."""
from pathlib import Path
import plistlib
import subprocess
import tempfile
import uuid


OUTPUT = Path(__file__).resolve().parents[1] / 'build'
SHARED = {'Type': 'ExtensionInput'}


def variable(ref):
    return {'WFSerializationType': 'WFTextTokenAttachment', 'Value': ref}


def text(prefix, ref=None):
    value = {'string': prefix}
    if ref:
        value['string'] += '\ufffc'
        value['attachmentsByRange'] = {'{%d, 1}' % len(prefix): ref}
    return {'WFSerializationType': 'WFTextTokenString', 'Value': value}


def headers(token):
    items = [
        {'WFItemType': 0, 'WFKey': text('Authorization'), 'WFValue': text('Bearer ', token)},
        {'WFItemType': 0, 'WFKey': text('Content-Type'), 'WFValue': text('application/octet-stream')},
    ]
    return {'WFSerializationType': 'WFDictionaryFieldValue', 'Value': {'WFDictionaryFieldValueItems': items}}


class Shortcut:
    def __init__(self):
        self.actions = []
        self.questions = []

    def add(self, action, output='', **params):
        ident = str(uuid.uuid4()).upper()
        params['UUID'] = ident
        self.actions.append({'WFWorkflowActionIdentifier': 'is.workflow.actions.' + action,
                             'WFWorkflowActionParameters': params})
        return {'Type': 'ActionOutput', 'OutputUUID': ident, 'OutputName': output}

    def question(self, key, prompt):
        self.questions.append(dict(Category='Parameter', ActionIndex=len(self.actions) - 1,
                                   ParameterKey=key, Text=prompt, DefaultValue=''))

    def begin_if(self, ref, condition, **params):
        group = str(uuid.uuid4()).upper()
        self.add('conditional', WFControlFlowMode=0, GroupingIdentifier=group, WFCondition=condition,
                 WFInput={'Type': 'Variable', 'Variable': variable(ref)}, **params)
        return group

    def end_if(self, group):
        return self.add('conditional', 'If Result', WFControlFlowMode=2, GroupingIdentifier=group)

    def stop_if(self, ref, condition, message, **params):
        group = self.begin_if(ref, condition, **params)
        self.add('showresult', Text=message)
        self.add('exit')
        self.end_if(group)

    def match(self, ref, pattern):
        return self.add('text.match', 'Matches', WFMatchTextPattern=pattern, text=text('', ref))

    def document(self):
        count = self.add('count', 'Count', Input=variable(SHARED), WFCountType='Items')
        self.stop_if(count, 5, '请每次分享一份文件。Share one item at a time.', WFNumberValue='1')
        ext = self.add('properties.files', 'File Extension', WFInput=variable(SHARED),
                       WFContentItemPropertyName='File Extension')
        # Match file extensions instead of localized names returned by Get Type.
        convert = self.begin_if(self.match(ext, r'(?i)^(heic|heif|webp|tiff?|bmp|gif|avif)$'), 100)
        self.add('image.convert', 'Converted Image', WFInput=variable(SHARED), WFImageFormat='JPEG',
                 WFImageCompressionQuality=0.95, WFImagePreserveMetadata=False)
        self.add('conditional', WFControlFlowMode=1, GroupingIdentifier=convert)
        original = self.begin_if(self.match(ext, r'(?i)^(pdf|png|jpe?g)$'), 100)
        self.add('getitemfromlist', 'Item from List', WFInput=variable(SHARED), WFItemSpecifier='First Item')
        self.add('conditional', WFControlFlowMode=1, GroupingIdentifier=original)
        self.add('makepdf', 'PDF', WFInput=variable(SHARED), WFPDFIncludeMargin=False)
        self.end_if(original)
        return self.end_if(convert)

    def relay(self, document):
        url = self.add('gettext', 'Text', WFTextActionText='')
        self.question('WFTextActionText', '中转完整地址 / HTTPS endpoint (https://your.domain/v1/share)')
        token = self.add('gettext', 'Text', WFTextActionText='')
        self.question('WFTextActionText', '粘贴 ios-token 文件内容 / Paste the contents of ~/.paper-inbox/ios-token')
        self.stop_if(self.match(url, r'\Ahttps://[A-Za-z0-9.-]+(:[0-9]{1,5})?/v1/share\z'), 101,
                     '请检查中转地址。Use https://your.domain/v1/share')
        self.stop_if(self.match(token, r'\A[a-f0-9]{64}\z'), 101, '请检查令牌。Check your ios-token.')
        return self.add('downloadurl', 'Contents of URL', WFURL=text('', url), WFHTTPMethod='POST',
                        WFHTTPHeaders=headers(token), WFHTTPBodyType='File', WFRequestVariable=variable(document))

    def lan(self, document):
        encoded = self.add('base64encode', 'Base64 Encoded', WFInput=variable(document),
                           WFEncodeMode='Encode', WFBase64LineBreakMode='None')
        # File bytes go only to stdin. Never interpolate share input into a shell command.
        result = self.add('runsshscript', 'Shell Script Result', WFInput=variable(encoded),
                          WFSSHHost='', WFSSHUser='', WFSSHPort='22', WFSSHAuthenticationType='SSH Key',
                          WFSSHScript='python3 "$HOME/KindleInbox-tools/kindle-push/scripts/ios_lan.py"')
        self.question('WFSSHHost', '同网电脑地址 / Computer on your Wi-Fi (e.g. 192.168.1.20)')
        self.question('WFSSHUser', '电脑登录用户名 / SSH username on this computer')
        return result

    def workflow(self, mode):
        document = self.document()
        result = self.lan(document) if mode == 'LAN' else self.relay(document)
        self.add('showresult', Text=text('', result))
        return dict(WFWorkflowActions=self.actions, WFWorkflowImportQuestions=self.questions,
                    WFWorkflowIcon=dict(WFWorkflowIconStartColor=463140863, WFWorkflowIconGlyphNumber=59511),
                    WFWorkflowTypes=['ActionExtension'], WFWorkflowHasShortcutInputVariables=True,
                    WFWorkflowInputContentItemClasses=['WFPDFContentItem', 'WFImageContentItem',
                                                       'WFSafariWebPageContentItem'],
                    WFWorkflowNoInputBehavior={'Name': 'WFWorkflowNoInputBehaviorShowError',
                        'Parameters': {'Error': '请从共享菜单发送。Start from the share sheet.'}})


def main():
    OUTPUT.mkdir(exist_ok=True)
    with tempfile.TemporaryDirectory(dir=OUTPUT) as temp:
        for mode in ('LAN', 'Relay'):
            name = 'Kindle-' + mode + '.shortcut'
            source = Path(temp) / ('unsigned-' + name)
            source.write_bytes(plistlib.dumps(Shortcut().workflow(mode), fmt=plistlib.FMT_BINARY))
            signed = Path(temp) / name
            for attempt in range(3):
                result = subprocess.run(['shortcuts', 'sign', '--mode', 'anyone', '-i', source, '-o', signed])
                if result.returncode == 0:
                    break
                signed.unlink(missing_ok=True)
            result.check_returncode()
        for signed in Path(temp).glob('Kindle-*.shortcut'):
            signed.replace(OUTPUT / signed.name)


if __name__ == '__main__':
    main()
