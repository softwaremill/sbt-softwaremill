package com.softwaremill

import sbt.Keys._
import sbt._
import sbt.softwaremill.TerminalReader
import sbtdynver.DynVerPlugin.autoImport.dynverTagPrefix
import java.net.URI

trait Publish {
  lazy val ossPublishSettings = Seq(
    organizationHomepage := Some(uri("https://softwaremill.com")),
    homepage := Some(uri("http://softwaremill.com/open-source")),
    licenses := Seq(License.Apache2),
    developers := List(
      Developer(
        id = "softwaremill",
        name = "SoftwareMill",
        email = "info@softwaremill.com",
        url = URI.create("https://softwaremill.com")
      )
    ),
    updateDocs := Def.uncached(UpdateVersionInDocs(sLog.value, organization.value, version.value)),
    commands += releaseCommand
  )

  lazy val noPublishSettings =
    Seq(publish := {}, publishLocal := {}, publishArtifact := false)

  val updateDocs = taskKey[Seq[File]]("Update docs during a release")

  /** Prepares a release: updates the docs, commits the changes, tags the commit and pushes the changes.
    *
    * Usage: `release [version] [--push | --no-push]`. When the version is missing, asks for it. Without `--push` or `--no-push`, asks
    * whether to push. With `--no-push`, the commit and tag are left to push manually. `sbt "release 1.2.3 --push"` runs non-interactively.
    */
  private val releaseCommand = Command.args("release", "[version] [--push | --no-push]") { (state, args) =>
    val (flags, positional) = args.partition(_.startsWith("--"))
    val unknown = flags.filterNot(Set(PushFlag, NoPushFlag)) ++ positional.drop(1)
    if (unknown.nonEmpty) sys.error(s"Aborting, unknown arguments: ${unknown.mkString(" ")}")
    val push = (flags.contains(PushFlag), flags.contains(NoPushFlag)) match {
      case (true, true)  => sys.error(s"Aborting, $PushFlag and $NoPushFlag can't be used together")
      case (true, false) => Some(true)
      case (false, true) => Some(false)
      case _             => None
    }

    var s = state
    s.log.info("Current version:")
    s = processCommandOrThrow("version", s)
    val version = positional.headOption.getOrElse(readNextVersion())

    val tagPrefix = Project.extract(s).getOpt(ThisBuild / dynverTagPrefix).getOrElse("v")
    val tag = tagPrefix + version

    s = processCommandOrThrow(s"""set ThisBuild/version := "$version"""", s)

    val (s2, files) = Project.extract(s).runTask(updateDocs, s)
    s = s2
    s = addFilesToGit(s, files)

    s.log.info(s"\nDocs updated, git status:\n")
    s = processCommandOrThrow(s"git status", s)
    s.log.info(s"\n")

    s = processCommandOrThrow(s"""git commit -m "Release $version"""", s)

    s.log.info(s"Tagging release as: $tag")
    s = processCommandOrThrow(s"git tag $tag", s)

    push match {
      case Some(false) => s.log.info(s"Not pushing; to publish the release, run: git push && git push origin $tag"); s
      case _           => pushChanges(s, push.contains(true))
    }
  }

  private val PushFlag = "--push"
  private val NoPushFlag = "--no-push"

  private def readNextVersion(): String =
    TerminalReader.readLine("Release version: ") match {
      case Some("")    => sys.error("Aborting, empty version provided!")
      case None        => sys.error("Aborting, no version provided!")
      case Some(input) => input
    }

  private def addFilesToGit(state: State, fs: Seq[File]): State =
    fs.foldLeft(state) { case (s, f) =>
      processCommandOrThrow(s"git add ${f.getAbsolutePath}", s)
    }

  private def pushChanges(state: State, push: Boolean): State =
    if (push || TerminalReader.readLine("Push changes? [y/n] ").contains("y")) {
      val state2 = processCommandOrThrow(s"git push", state)
      processCommandOrThrow(s"git push --tags", state2)
    } else sys.error("Aborting, not pushing changes")

  private def processCommandOrThrow(command: String, state: State): State =
    Command.process(command, state, msg => throw new RuntimeException(msg))
}

object Publish extends Publish
