/**
 * Lists every class, method and field a PacketSpy jar uses that the given game jars don't have.
 * Shared by the Fabric build and the NeoForge build (neoforge/), which load it with a GroovyClassLoader.
 */
class JarCheck {
    /** packages: only owners starting with one of these are checked, e.g. net/minecraft/ */
    static Set<String> problems(File jarFile, List<File> gameJars, List<String> packages) {
        def zips = gameJars.collect { new java.util.zip.ZipFile(it) }
        def classCache = [:]
        def readClass = { String name ->
            if (!classCache.containsKey(name)) {
                def node = null
                for (zip in zips) {
                    def entry = zip.getEntry(name + '.class')
                    if (entry != null) {
                        node = new org.objectweb.asm.tree.ClassNode()
                        zip.getInputStream(entry).withCloseable { new org.objectweb.asm.ClassReader(it).accept(node, org.objectweb.asm.ClassReader.SKIP_CODE) }
                        break
                    }
                }
                classCache[name] = node
            }
            classCache[name]
        }
        // Looks for a member in the class, its superclasses and interfaces. JDK classes are checked with
        // reflection; other libraries (Netty, ...) can't be checked here and only count as having the
        // member if its name isn't an obfuscated Minecraft name.
        def hasMember
        hasMember = { String owner, String name, String desc, boolean field ->
            def node = readClass(owner)
            if (node == null) {
                if (owner.startsWith('java/')) {
                    try {
                        def type = Class.forName(owner.replace('/', '.'), false, ClassLoader.getPlatformClassLoader())
                        def all = []
                        for (def c = type; c != null; c = c.superclass) {
                            all += field ? c.declaredFields.toList() : c.declaredMethods.toList()
                        }
                        all += field ? type.fields.toList() : type.methods.toList()
                        return all.any {
                            it.name == name && (field ? org.objectweb.asm.Type.getDescriptor(it.type) : org.objectweb.asm.Type.getMethodDescriptor(it)) == desc
                        }
                    } catch (ClassNotFoundException ignored) {
                        return true
                    }
                }
                return !(name ==~ /(method|field|comp)_\d+/)
            }
            def members = field ? node.fields : node.methods
            if (members.any { it.name == name && it.desc == desc }) return true
            def parents = (node.superName ? [node.superName] : []) + node.interfaces
            parents.any { hasMember(it, name, desc, field) }
        }

        def isMinecraft = { String owner -> packages.any { owner.startsWith(it) } }
        def problems = new TreeSet<String>()
        def checkType = { org.objectweb.asm.Type type ->
            while (type.sort == org.objectweb.asm.Type.ARRAY) type = type.elementType
            if (type.sort == org.objectweb.asm.Type.OBJECT && isMinecraft(type.internalName) && readClass(type.internalName) == null) {
                problems << "missing class ${type.internalName}"
            }
        }
        def checkMember = { String owner, String name, String desc, boolean field, String user ->
            if (owner.startsWith('[') || !isMinecraft(owner)) return
            if (readClass(owner) == null) {
                problems << "missing class ${owner} (used by ${user})"
            } else if (!hasMember(owner, name, desc, field)) {
                problems << "missing ${field ? 'field' : 'method'} ${owner}.${name}${desc} (used by ${user})"
            }
        }

        new java.util.zip.ZipFile(jarFile).withCloseable { modZip ->
            modZip.entries().findAll { it.name.startsWith('org/ander507/') && it.name.endsWith('.class') }.each { entry ->
                def node = new org.objectweb.asm.tree.ClassNode()
                modZip.getInputStream(entry).withCloseable { new org.objectweb.asm.ClassReader(it).accept(node, 0) }
                ([node.superName] + node.interfaces).findAll { it }.each { checkType(org.objectweb.asm.Type.getObjectType(it)) }
                node.fields.each { checkType(org.objectweb.asm.Type.getType(it.desc)) }
                node.methods.each { method ->
                    org.objectweb.asm.Type.getArgumentTypes(method.desc).each { checkType(it) }
                    checkType(org.objectweb.asm.Type.getReturnType(method.desc))
                    method.instructions.each { insn ->
                        if (insn instanceof org.objectweb.asm.tree.MethodInsnNode) {
                            checkMember(insn.owner, insn.name, insn.desc, false, node.name)
                        } else if (insn instanceof org.objectweb.asm.tree.FieldInsnNode) {
                            checkMember(insn.owner, insn.name, insn.desc, true, node.name)
                        } else if (insn instanceof org.objectweb.asm.tree.TypeInsnNode) {
                            checkType(org.objectweb.asm.Type.getObjectType(insn.desc))
                        } else if (insn instanceof org.objectweb.asm.tree.LdcInsnNode && insn.cst instanceof org.objectweb.asm.Type) {
                            checkType(insn.cst)
                        } else if (insn instanceof org.objectweb.asm.tree.InvokeDynamicInsnNode) {
                            insn.bsmArgs.findAll { it instanceof org.objectweb.asm.Handle }.each { org.objectweb.asm.Handle h ->
                                checkMember(h.owner, h.name, h.desc, h.tag <= org.objectweb.asm.Opcodes.H_PUTSTATIC, node.name)
                            }
                        }
                    }
                }
            }

            // Mixin targets (obfuscated jars keep them in the refmap; unobfuscated ones by name)
            def refmapEntry = modZip.entries().find { it.name.endsWith('refmap.json') }
            if (refmapEntry != null) {
                def refmap = new groovy.json.JsonSlurper().parse(modZip.getInputStream(refmapEntry))
                refmap.mappings.each { mixin, refs ->
                    refs.values().each { String ref ->
                        def m = ref =~ /^L([^;]+);([^(:]+)(\(.*)$/
                        if (m.matches()) checkMember(m.group(1), m.group(2), m.group(3), false, mixin)
                    }
                }
            }
        }
        zips.each { it.close() }
        return problems
    }
}
